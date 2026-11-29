package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.healbo.ai.AiProperties;
import com.healbo.ai.ModelCallLogger;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.service.collection.request.DropCollectionReq;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataJpaTest
@Testcontainers
class KnowledgeDepartmentRetrievalIT {
    private static final String MILVUS_HOST = System.getenv().getOrDefault("MILVUS_HOST", "localhost");
    private static final int MILVUS_PORT = Integer.parseInt(System.getenv().getOrDefault("MILVUS_PORT", "19530"));
    private static final int DIMENSION = 3;
    private static final AiProperties AI_PROPERTIES = new AiProperties(
        "http://localhost", "offline-key", "offline-chat", "offline-embedding", DIMENSION,
        MILVUS_HOST, MILVUS_PORT);
    private static final ModelCallLogger MODEL_LOGGER = new ModelCallLogger();

    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    @Autowired
    private KnowledgeDocumentRepository documents;

    @Autowired
    private KnowledgeChunkRepository chunks;

    @Autowired
    private DepartmentRepository departments;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactions;

    private MilvusKnowledgeStore store;
    private String collectionName;

    @AfterEach
    void cleanStoreAndCollection() {
        if (store != null) {
            store.close();
        }
        if (collectionName != null) {
            MilvusClientV2 client = new MilvusClientV2(ConnectConfig.builder()
                .uri("http://" + MILVUS_HOST + ":" + MILVUS_PORT).build());
            try {
                if (Boolean.TRUE.equals(client.hasCollection(HasCollectionReq.builder()
                    .collectionName(collectionName).build()))) {
                    client.dropCollection(DropCollectionReq.builder()
                        .collectionName(collectionName).build());
                }
            } finally {
                client.close();
            }
        }
    }

    @Test
    void departmentARetrievalNeverReturnsDepartmentBChunksFromRealMilvusAndMysql() {
        Department departmentA = departments.save(new Department("内科", "A"));
        Department departmentB = departments.save(new Department("外科", "B"));
        KnowledgeDocument documentA = saveDraft("A科室资料", departmentA.getId(), "只属于A的已审核内容");
        KnowledgeDocument documentB = saveDraft("B科室资料", departmentB.getId(), "只属于B的已审核内容");
        String vectorA = documentA.getId() + ":1:0";
        String vectorB = documentB.getId() + ":1:0";
        collectionName = "task4_department_it_" + UUID.randomUUID().toString().replace("-", "");
        store = new MilvusKnowledgeStore(MILVUS_HOST, MILVUS_PORT, collectionName, DIMENSION);
        KnowledgeIndexService indexService = new KnowledgeIndexService(
            documents, chunks, new DeterministicEmbeddingModel(), store, transactions,
            MODEL_LOGGER, AI_PROPERTIES);
        indexService.approveAndIndex(documentA.getId());
        indexService.approveAndIndex(documentB.getId());
        KnowledgeRetriever retriever = new KnowledgeRetriever(
            new DeterministicEmbeddingModel(), store, chunks, documents, MODEL_LOGGER, AI_PROPERTIES,
            new KnowledgeRetrievalProperties(0.65));

        List<TextSegment> filtered = retriever.retrieve("科室资料", departmentA.getId());
        assertThat(filtered).singleElement().satisfies(segment -> {
            assertThat(segment.text()).isEqualTo("只属于A的已审核内容");
            assertThat(segment.metadata().getString("departmentId"))
                .isEqualTo(departmentA.getId().toString());
            assertThat(segment.metadata().getString("chunkId")).isEqualTo(vectorA);
        });
        assertThat(retriever.retrieve("科室资料", null))
            .extracting(segment -> segment.metadata().getString("chunkId"))
            .containsExactlyInAnyOrder(vectorA, vectorB);
    }

    @Test
    void approvedSecondVersionSupersedesFirstAcrossRealMysqlAndMilvus() {
        KnowledgeDocument first = saveDraft("版本规则", null, "第一版挂号规则");
        KnowledgeDocument second = documents.save(new KnowledgeDocument(
            "版本规则", first.getSourceName(), "第二版挂号规则", "integration-admin", 2));
        collectionName = "task4_version_it_" + UUID.randomUUID().toString().replace("-", "");
        store = new MilvusKnowledgeStore(MILVUS_HOST, MILVUS_PORT, collectionName, DIMENSION);
        KnowledgeIndexService indexService = new KnowledgeIndexService(
            documents, chunks, new DeterministicEmbeddingModel(), store, transactions,
            MODEL_LOGGER, AI_PROPERTIES);
        indexService.approveAndIndex(first.getId());
        indexService.approveAndIndex(second.getId());
        KnowledgeRetriever retriever = new KnowledgeRetriever(
            new DeterministicEmbeddingModel(), store, chunks, documents, MODEL_LOGGER, AI_PROPERTIES,
            new KnowledgeRetrievalProperties(0.65));

        assertThat(documents.findById(first.getId())).hasValueSatisfying(saved ->
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.ARCHIVED));
        assertThat(retriever.retrieve("挂号规则", null)).singleElement()
            .satisfies(segment -> assertThat(segment.text()).isEqualTo("第二版挂号规则"));
    }

    @Test
    void failedSecondVersionIndexingKeepsFirstApprovedVersionRetrievable() {
        KnowledgeDocument first = saveDraft("版本规则", null, "第一版挂号规则");
        KnowledgeDocument second = documents.save(new KnowledgeDocument(
            "版本规则", first.getSourceName(), "第二版挂号规则", "integration-admin", 2));
        collectionName = "task4_version_failure_it_" + UUID.randomUUID().toString().replace("-", "");
        store = new MilvusKnowledgeStore(MILVUS_HOST, MILVUS_PORT, collectionName, DIMENSION);
        KnowledgeIndexService indexService = new KnowledgeIndexService(
            documents, chunks, new DeterministicEmbeddingModel(), store, transactions,
            MODEL_LOGGER, AI_PROPERTIES);
        indexService.approveAndIndex(first.getId());
        KnowledgeIndexService failingIndexService = new KnowledgeIndexService(
            documents, chunks, new FailingSecondVersionEmbeddingModel(), store, transactions,
            MODEL_LOGGER, AI_PROPERTIES);

        assertThatThrownBy(() -> failingIndexService.approveAndIndex(second.getId()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        assertThat(documents.findById(first.getId())).hasValueSatisfying(saved ->
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.APPROVED));
        KnowledgeRetriever retriever = new KnowledgeRetriever(
            new DeterministicEmbeddingModel(), store, chunks, documents, MODEL_LOGGER, AI_PROPERTIES,
            new KnowledgeRetrievalProperties(0.65));
        assertThat(retriever.retrieve("挂号规则", null)).singleElement()
            .satisfies(segment -> assertThat(segment.text()).isEqualTo("第一版挂号规则"));
    }

    @Test
    void unknownPolicyQuestionGetsNoContextFromRealMilvusWithApprovedIrrelevantDocument() {
        KnowledgeDocument document = saveDraft("已审核门诊时间", null, "门诊开放至下午五点。");
        collectionName = "task4_relevance_it_" + UUID.randomUUID().toString().replace("-", "");
        store = new MilvusKnowledgeStore(MILVUS_HOST, MILVUS_PORT, collectionName, DIMENSION);
        KnowledgeIndexService indexService = new KnowledgeIndexService(
            documents, chunks, new DeterministicEmbeddingModel(), store, transactions,
            MODEL_LOGGER, AI_PROPERTIES);
        indexService.approveAndIndex(document.getId());
        KnowledgeRetriever retriever = new KnowledgeRetriever(
            new OrthogonalQueryEmbeddingModel(), store, chunks, documents, MODEL_LOGGER, AI_PROPERTIES,
            new KnowledgeRetrievalProperties(0.65));

        assertThat(retriever.retrieve("医保异地报销最新政策是什么", null)).isEmpty();
    }

    private KnowledgeDocument saveDraft(String title, Long departmentId, String content) {
        KnowledgeDocument document = new KnowledgeDocument(
            title, title + ".md", content, "integration-admin", 1, departmentId);
        return documents.save(document);
    }

    private static final class FailingSecondVersionEmbeddingModel implements EmbeddingModel {
        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> textSegments) {
            if (textSegments.stream().anyMatch(segment -> segment.text().contains("第二版"))) {
                throw new IllegalStateException("forced second-version embedding failure");
            }
            return Response.from(textSegments.stream()
                .map(segment -> Embedding.from(new float[] {1, 0, 0})).toList());
        }
    }

    private static final class OrthogonalQueryEmbeddingModel implements EmbeddingModel {
        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> textSegments) {
            return Response.from(textSegments.stream()
                .map(segment -> Embedding.from(new float[] {0, 1, 0})).toList());
        }
    }

    private static final class DeterministicEmbeddingModel implements EmbeddingModel {
        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> textSegments) {
            return Response.from(textSegments.stream()
                .map(segment -> Embedding.from(new float[] {1, 0, 0})).toList());
        }
    }
}
