package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.embedding.Embedding;
import com.healbo.ai.AiProperties;
import com.healbo.ai.ModelCallException;
import com.healbo.ai.ModelCallLogger;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

class KnowledgeRetrieverTest {
    private static final float[] VECTOR = {0.1f, 0.2f};

    private final EmbeddingModel model = mock(EmbeddingModel.class);
    private final MilvusKnowledgeStore store = mock(MilvusKnowledgeStore.class);
    private final KnowledgeChunkRepository chunks = mock(KnowledgeChunkRepository.class);
    private final KnowledgeDocumentRepository documents = mock(KnowledgeDocumentRepository.class);
    private final ModelCallLogger modelLogger = mock(ModelCallLogger.class);
    private final AiProperties properties = new AiProperties(
        "http://localhost", "offline-key", "offline-chat", "offline-embedding", 2, "localhost", 19530);
    private final KnowledgeRetrievalProperties retrievalProperties = new KnowledgeRetrievalProperties(0.65);
    private final KnowledgeRetriever retriever = new KnowledgeRetriever(
        model, store, chunks, documents, modelLogger, properties, retrievalProperties);

    @AfterEach
    void clearTrace() {
        MDC.remove("traceId");
    }

    @Test
    void addsConfiguredInstructionOnlyToSearchInput() {
        AiProperties localModel = new AiProperties(
            "http://chat.example/v1", "test-key", "test-chat", "Qwen3-Embedding-0.6B",
            2, "localhost", 19530, "http://localhost:9090/v1", null,
            "Retrieve relevant hospital passages", "healbo_knowledge_qwen3_0_6b");
        var localRetriever = new KnowledgeRetriever(
            model, store, chunks, documents, modelLogger, localModel, retrievalProperties);
        String embeddingInput = "Instruct: Retrieve relevant hospital passages\nQuery:挂号时间";
        when(model.embed(embeddingInput)).thenReturn(Response.from(Embedding.from(VECTOR)));
        when(store.search(VECTOR, 5, null)).thenReturn(List.of());

        assertThat(localRetriever.retrieve("挂号时间")).isEmpty();

        verify(model).embed(embeddingInput);
    }

    @Test
    void logsOneEmbeddingCallWithTraceModelAndTokenUsage() {
        MDC.put("traceId", "embedding-trace");
        when(model.embed("问题")).thenReturn(Response.from(Embedding.from(VECTOR), new TokenUsage(5)));
        when(store.search(any(float[].class), eq(5), isNull())).thenReturn(List.of());

        retriever.retrieve("问题", null, "synthetic-patient");

        verify(modelLogger).log(eq("synthetic-patient"), eq("embedding-trace"), eq("EMBED"), eq("offline-embedding"),
            eq("healbo-embedding-v1"), anyLong(), eq(true), eq(0), eq(5));
    }

    @Test
    void logsEmbeddingFailureWithoutRawQueryOrProviderMessage() {
        when(model.embed("raw private question")).thenThrow(new IllegalStateException("provider failed"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> retriever.retrieve("raw private question"))
            .isInstanceOf(ModelCallException.class)
            .hasCauseInstanceOf(IllegalStateException.class);

        verify(modelLogger).log(isNull(), any(), eq("EMBED"), eq("offline-embedding"),
            eq("healbo-embedding-v1"), anyLong(), eq(false), eq(0), isNull());
    }

    @Test
    void returnsEmptyWhenMilvusHasNoMatches() {
        when(model.embed("问题")).thenReturn(Response.from(Embedding.from(VECTOR)));
        when(store.search(any(float[].class), eq(5), isNull())).thenReturn(List.of());

        assertThat(retriever.retrieve("问题")).isEmpty();

        ArgumentCaptor<float[]> vector = ArgumentCaptor.forClass(float[].class);
        verify(store).search(vector.capture(), eq(5), isNull());
        assertThat(vector.getValue()).containsExactly(VECTOR);
        verifyNoInteractions(chunks, documents);
    }

    @Test
    void returnsNoContextWhenEveryVectorMatchIsBelowRelevanceThreshold() {
        when(model.embed("未知政策问题")).thenReturn(Response.from(Embedding.from(VECTOR)));
        when(store.search(any(float[].class), eq(5), isNull())).thenReturn(List.of(
            new MilvusKnowledgeStore.VectorMatch("irrelevant-1", 0.64),
            new MilvusKnowledgeStore.VectorMatch("irrelevant-2", 0.20)
        ));

        assertThat(retriever.retrieve("未知政策问题")).isEmpty();
        verifyNoInteractions(chunks, documents);
    }

    @Test
    void keepsMatchesAtOrAboveThresholdWithoutExposingScoreAsMedicalConfidence() {
        KnowledgeDocument document = approvedDocument(10L, "就诊时间", 1);
        when(model.embed("几点下班")).thenReturn(Response.from(Embedding.from(VECTOR)));
        when(store.search(any(float[].class), eq(5), isNull())).thenReturn(List.of(
            new MilvusKnowledgeStore.VectorMatch("above", 0.80),
            new MilvusKnowledgeStore.VectorMatch("equal", 0.65),
            new MilvusKnowledgeStore.VectorMatch("below", 0.649)
        ));
        when(chunks.findByMilvusIdIn(anyCollection())).thenReturn(List.of(
            chunk("above", 10L, "高相关度资料"),
            chunk("equal", 10L, "阈值相关资料")
        ));
        when(documents.findAllById(anyIterable())).thenReturn(List.of(document));

        List<TextSegment> result = retriever.retrieve("几点下班");

        assertThat(result).extracting(segment -> segment.metadata().getString("chunkId"))
            .containsExactly("above", "equal");
        assertThat(result).allSatisfy(segment ->
            assertThat(segment.metadata().toMap()).doesNotContainKeys("score", "confidence"));
    }

    @Test
    void loadsApprovedChunkTextFromMysqlInMatchOrderWithCitationMetadata() {
        KnowledgeDocument first = approvedDocument(10L, "就诊时间", 3);
        ReflectionTestUtils.setField(first, "departmentId", 7L);
        KnowledgeDocument second = approvedDocument(20L, "预约须知", 1);
        when(model.embed("几点下班")).thenReturn(Response.from(Embedding.from(VECTOR)));
        when(store.search(any(float[].class), eq(5), eq(7L))).thenReturn(List.of(
            new MilvusKnowledgeStore.VectorMatch("20:1:0", 0.99),
            new MilvusKnowledgeStore.VectorMatch("10:3:1", 0.98)
        ));
        when(chunks.findByMilvusIdIn(anyCollection())).thenReturn(List.of(
            chunk("10:3:1", 10L, "门诊开放至下午五点。"),
            chunk("20:1:0", 20L, "请提前预约。")
        ));
        when(documents.findAllById(anyIterable())).thenReturn(List.of(first, second));

        List<TextSegment> result = retriever.retrieve("几点下班", 7L);

        assertThat(result).extracting(TextSegment::text)
            .containsExactly("请提前预约。", "门诊开放至下午五点。");
        assertThat(result.get(0).metadata().toMap()).containsExactlyInAnyOrderEntriesOf(Map.of(
            "chunkId", "20:1:0",
            "documentId", "20",
            "version", "1",
            "title", "预约须知",
            "approvalStatus", "APPROVED"
        ));
        assertThat(result.get(1).metadata().toMap()).containsExactlyInAnyOrderEntriesOf(Map.of(
            "chunkId", "10:3:1",
            "documentId", "10",
            "version", "3",
            "title", "就诊时间",
            "approvalStatus", "APPROVED",
            "departmentId", "7"
        ));
        assertThat(result).allSatisfy(segment ->
            assertThat(segment.metadata().toMap()).doesNotContainKeys("score", "confidence"));
        verify(store).search(any(float[].class), eq(5), eq(7L));

        ArgumentCaptor<Collection<String>> chunkIds = ArgumentCaptor.captor();
        verify(chunks).findByMilvusIdIn(chunkIds.capture());
        assertThat(chunkIds.getValue()).containsExactly("20:1:0", "10:3:1");
        ArgumentCaptor<Iterable<Long>> documentIds = ArgumentCaptor.captor();
        verify(documents).findAllById(documentIds.capture());
        assertThat(documentIds.getValue()).containsExactlyInAnyOrder(20L, 10L);
    }

    @Test
    void neverReturnsTwoApprovedVersionsOfTheSameSource() {
        KnowledgeDocument version1 = approvedDocument(10L, "挂号规则", 1);
        KnowledgeDocument version2 = approvedDocument(20L, "挂号规则", 2);
        when(model.embed("挂号规则")).thenReturn(Response.from(Embedding.from(VECTOR)));
        when(store.search(any(float[].class), eq(5), isNull())).thenReturn(List.of(
            new MilvusKnowledgeStore.VectorMatch("20:2:0", 0.99),
            new MilvusKnowledgeStore.VectorMatch("10:1:0", 0.98)
        ));
        when(chunks.findByMilvusIdIn(anyCollection())).thenReturn(List.of(
            chunk("20:2:0", 20L, "最新已审核规则"),
            chunk("10:1:0", 10L, "旧已审核规则")
        ));
        when(documents.findAllById(anyIterable())).thenReturn(List.of(version1, version2));

        assertThat(retriever.retrieve("挂号规则"))
            .extracting(segment -> segment.metadata().getString("chunkId"))
            .containsExactly("20:2:0");
    }

    @Test
    void excludesDocumentsThatAreNoLongerApprovedInMysql() {
        KnowledgeDocument approved = approvedDocument(10L, "有效资料", 1);
        KnowledgeDocument draft = new KnowledgeDocument("草稿", "draft.md", "未发布", "admin01", 1);
        ReflectionTestUtils.setField(draft, "id", 20L);
        KnowledgeDocument archived = approvedDocument(30L, "归档资料", 2);
        archived.archive();
        when(model.embed("问题")).thenReturn(Response.from(Embedding.from(VECTOR)));
        when(store.search(any(float[].class), eq(5), isNull())).thenReturn(List.of(
            new MilvusKnowledgeStore.VectorMatch("draft", 0.99),
            new MilvusKnowledgeStore.VectorMatch("approved", 0.98),
            new MilvusKnowledgeStore.VectorMatch("archived", 0.97)
        ));
        when(chunks.findByMilvusIdIn(anyCollection())).thenReturn(List.of(
            chunk("approved", 10L, "已审核内容"),
            chunk("draft", 20L, "草稿内容"),
            chunk("archived", 30L, "归档内容")
        ));
        when(documents.findAllById(anyIterable())).thenReturn(List.of(approved, draft, archived));

        assertThat(retriever.retrieve("问题"))
            .extracting(segment -> segment.metadata().getString("chunkId"))
            .containsExactly("approved");
    }

    @Test
    void skipsMissingMysqlRowsAndDuplicateVectorMatches() {
        when(model.embed("问题")).thenReturn(Response.from(Embedding.from(VECTOR)));
        when(store.search(any(float[].class), eq(5), isNull())).thenReturn(List.of(
            new MilvusKnowledgeStore.VectorMatch("present", 0.99),
            new MilvusKnowledgeStore.VectorMatch("present", 0.98),
            new MilvusKnowledgeStore.VectorMatch("missing-row", 0.97)
        ));
        when(chunks.findByMilvusIdIn(anyCollection())).thenReturn(List.of(
            chunk("present", 10L, "存在的内容")
        ));
        when(documents.findAllById(anyIterable())).thenReturn(List.of(
            approvedDocument(10L, "有效资料", 1)
        ));

        assertThat(retriever.retrieve("问题"))
            .extracting(segment -> segment.metadata().getString("chunkId"))
            .containsExactly("present");
    }

    @Test
    void implementsUnfilteredContentRetrieverForLangChain4j() {
        when(model.embed("问题")).thenReturn(Response.from(Embedding.from(VECTOR)));
        when(store.search(any(float[].class), eq(5), isNull())).thenReturn(List.of(
            new MilvusKnowledgeStore.VectorMatch("10:1:0", 0.9)
        ));
        when(chunks.findByMilvusIdIn(anyCollection())).thenReturn(List.of(
            chunk("10:1:0", 10L, "检索内容")
        ));
        when(documents.findAllById(anyIterable())).thenReturn(List.of(
            approvedDocument(10L, "有效资料", 1)
        ));

        List<Content> result = ((ContentRetriever) retriever).retrieve(Query.from("问题"));

        assertThat(result).singleElement().satisfies(content ->
            assertThat(content.textSegment().text()).isEqualTo("检索内容"));
    }

    private static KnowledgeChunk chunk(String milvusId, Long documentId, String content) {
        return new KnowledgeChunk(documentId, 0, content, milvusId);
    }

    private static KnowledgeDocument approvedDocument(Long id, String title, int version) {
        KnowledgeDocument document = new KnowledgeDocument(title, title + ".md", "完整原文", "admin01", version);
        ReflectionTestUtils.setField(document, "id", id);
        document.approve(Instant.parse("2026-01-01T00:00:00Z"));
        return document;
    }
}
