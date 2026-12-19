package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healbo.ai.AiProperties;
import com.healbo.ai.ModelCallLogger;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataJpaTest
@Import(KnowledgeIndexService.class)
@Testcontainers
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class KnowledgeIndexServiceIntegrationTest {
    private static final String REJECT_APPROVAL_TRIGGER = "reject_knowledge_approval";

    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4")
        .withCommand("mysqld", "--log-bin-trust-function-creators=1");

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
    private KnowledgeIndexService service;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private EmbeddingModel model;

    @MockitoBean
    private MilvusKnowledgeStore store;

    @MockitoBean
    private ModelCallLogger modelLogger;

    @MockitoBean
    private AiProperties properties;

    @BeforeEach
    void setUp() {
        when(model.embed(any(TextSegment.class)))
            .thenReturn(Response.from(Embedding.from(new float[] {0.5f, 0.25f})));
    }

    @AfterEach
    void cleanDatabase() {
        jdbc.execute("DROP TRIGGER IF EXISTS " + REJECT_APPROVAL_TRIGGER);
        chunks.deleteAll();
        documents.deleteAll();
    }

    @Test
    void sameFilenameHasIndependentVersionsAndApprovalPerDepartment() {
        jdbc.update("INSERT INTO department (name) VALUES ('scope test')");
        Long department = jdbc.queryForObject("SELECT id FROM department WHERE name = 'scope test'", Long.class);
        KnowledgeDocument general = documents.saveAndFlush(new KnowledgeDocument(
            "通用", "guide.md", "通用内容", "admin01", 1));
        KnowledgeDocument scoped = documents.saveAndFlush(new KnowledgeDocument(
            "专科", "guide.md", "科室内容", "admin01", 1, department));

        service.approveAndIndex(general.getId());
        service.approveAndIndex(scoped.getId());

        assertThat(documents.findFirstBySourceNameAndDepartmentIdOrderByVersionDesc("guide.md", null)
            .orElseThrow().getId()).isEqualTo(general.getId());
        assertThat(documents.findAllProjectedByOrderByCreatedAtDescIdDesc())
            .extracting(KnowledgeSummary::status)
            .containsExactly(KnowledgeStatus.APPROVED, KnowledgeStatus.APPROVED);
    }

    @Test
    void newApprovedVersionArchivesPreviousVersionInRealMysql() {
        KnowledgeDocument first = documents.saveAndFlush(new KnowledgeDocument(
            "挂号规则", "versioned.md", "第一版规则", "admin01", 1));
        service.approveAndIndex(first.getId());
        KnowledgeDocument second = documents.saveAndFlush(new KnowledgeDocument(
            "挂号规则", "versioned.md", "第二版规则", "admin01", 2));

        service.approveAndIndex(second.getId());

        assertThat(documents.findById(first.getId())).hasValueSatisfying(saved ->
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.ARCHIVED));
        assertThat(documents.findById(second.getId())).hasValueSatisfying(saved ->
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.APPROVED));
        verify(store).delete(List.of(first.getId() + ":1:0"));
    }

    @Test
    void failedNewVersionLeavesPreviousApprovedVersionActiveInRealMysql() {
        KnowledgeDocument first = documents.saveAndFlush(new KnowledgeDocument(
            "挂号规则", "versioned.md", "第一版规则", "admin01", 1));
        service.approveAndIndex(first.getId());
        KnowledgeDocument second = documents.saveAndFlush(new KnowledgeDocument(
            "挂号规则", "versioned.md", "第二版规则", "admin01", 2));
        doThrow(new IllegalStateException("forced indexing failure"))
            .when(store).upsert(eq(second.getId() + ":2:0"), any(), any());

        assertThatThrownBy(() -> service.approveAndIndex(second.getId()))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(documents.findById(first.getId())).hasValueSatisfying(saved ->
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.APPROVED));
        assertThat(documents.findById(second.getId())).hasValueSatisfying(saved ->
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.DRAFT));
        verify(store, never()).delete(List.of(first.getId() + ":1:0"));
    }

    @Test
    void concurrentApprovalWaitsForCommitAndCannotDeleteTheSuccessfulVectors() throws Exception {
        KnowledgeDocument document = documents.saveAndFlush(new KnowledgeDocument(
            "挂号规则", "concurrent.md", "周六可预约", "admin01", 1));
        Long documentId = document.getId();
        CountDownLatch firstUpsertStarted = new CountDownLatch(1);
        CountDownLatch allowFirstCommit = new CountDownLatch(1);
        AtomicInteger upserts = new AtomicInteger();
        doAnswer(invocation -> {
            if (upserts.incrementAndGet() == 1) {
                firstUpsertStarted.countDown();
                if (!allowFirstCommit.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting to release the first approval");
                }
            }
            return null;
        }).when(store).upsert(any(), any(), any());

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> service.approveAndIndex(documentId));
            assertThat(firstUpsertStarted.await(10, TimeUnit.SECONDS)).isTrue();
            CountDownLatch secondStarted = new CountDownLatch(1);
            var second = executor.submit(() -> {
                secondStarted.countDown();
                return service.approveAndIndex(documentId);
            });
            assertThat(secondStarted.await(10, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> second.get(500, TimeUnit.MILLISECONDS))
                .isInstanceOf(TimeoutException.class);

            allowFirstCommit.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS).status()).isEqualTo(KnowledgeStatus.APPROVED);
            assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(ResponseStatusException.class)
                .satisfies(failure -> assertThat(((ExecutionException) failure).getCause())
                    .hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND));
        } finally {
            allowFirstCommit.countDown();
        }

        assertThat(documents.findById(documentId)).hasValueSatisfying(saved ->
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.APPROVED));
        assertThat(chunks.findByDocumentIdOrderByChunkIndexAsc(documentId)).hasSize(1);
        verify(store, times(1)).upsert(any(), any(), any());
        verify(store, never()).delete(any());
    }

    @Test
    void commitTimeDatabaseFailureRollsBackChunksAndCleansCreatedVectors() {
        KnowledgeDocument document = documents.saveAndFlush(new KnowledgeDocument(
            "挂号规则", "rollback.md", "周六可预约", "admin01", 1));
        Long documentId = document.getId();
        jdbc.execute("""
            CREATE TRIGGER reject_knowledge_approval
            BEFORE UPDATE ON knowledge_document
            FOR EACH ROW
            BEGIN
                IF NEW.status = 'APPROVED' THEN
                    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'forced approval rollback';
                END IF;
            END
            """);

        assertThatThrownBy(() -> service.approveAndIndex(documentId))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(documents.findById(documentId)).hasValueSatisfying(saved -> {
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.DRAFT);
            assertThat(saved.getApprovedAt()).isNull();
        });
        assertThat(chunks.findByDocumentIdOrderByChunkIndexAsc(documentId)).isEmpty();
        verify(store).upsert(eq(documentId + ":1:0"), any(), any());
        verify(store).delete(eq(List.of(documentId + ":1:0")));
    }
}
