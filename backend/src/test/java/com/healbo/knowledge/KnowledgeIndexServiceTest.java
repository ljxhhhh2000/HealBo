package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.web.server.ResponseStatusException;

class KnowledgeIndexServiceTest {
    private static final float[] VECTOR = {0.5f, 0.25f};

    private final KnowledgeDocumentRepository documents = mock(KnowledgeDocumentRepository.class);
    private final KnowledgeChunkRepository chunks = mock(KnowledgeChunkRepository.class);
    private final EmbeddingModel model = mock(EmbeddingModel.class);
    private final MilvusKnowledgeStore store = mock(MilvusKnowledgeStore.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final TransactionStatus transaction = mock(TransactionStatus.class);
    private final KnowledgeDocument document = new KnowledgeDocument(
        "标题", "a.md", "第一段。\n\n第二段。", "admin01", 1
    );

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(document, "id", 1L);
        when(transactions.getTransaction(any())).thenReturn(transaction);
        when(documents.findByIdForUpdate(1L)).thenReturn(Optional.of(document));
        when(chunks.save(any(KnowledgeChunk.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(model.embed(any(TextSegment.class)))
            .thenReturn(Response.from(Embedding.from(VECTOR)));
    }

    @Test
    void failedEmbeddingDoesNotApproveDocument() {
        when(model.embed(any(TextSegment.class))).thenThrow(new RuntimeException("model down"));
        KnowledgeIndexService service = service();

        RuntimeException failure = org.junit.jupiter.api.Assertions.assertThrows(
            RuntimeException.class,
            () -> service.approveAndIndex(1L)
        );

        assertThat(failure).isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(document.getStatus()).isEqualTo(KnowledgeStatus.DRAFT);
        assertThat(document.getApprovedAt()).isNull();
        verify(documents, never()).save(any());
        verify(store, never()).upsert(any(), any(), anyMap());
    }

    @Test
    void approvesOnlyAfterEveryChunkIsEmbeddedAndUpsertedWithMetadata() {
        KnowledgeView view = service().approveAndIndex(1L);

        assertThat(document.getStatus()).isEqualTo(KnowledgeStatus.APPROVED);
        assertThat(document.getApprovedAt()).isNotNull();
        assertThat(view.status()).isEqualTo(KnowledgeStatus.APPROVED);
        verify(documents).save(document);

        ArgumentCaptor<KnowledgeChunk> savedChunks = ArgumentCaptor.forClass(KnowledgeChunk.class);
        verify(chunks).save(savedChunks.capture());
        assertThat(savedChunks.getAllValues()).extracting(KnowledgeChunk::getChunkIndex)
            .containsExactly(0);
        assertThat(savedChunks.getAllValues()).extracting(KnowledgeChunk::getContent)
            .containsExactly("第一段。\n\n第二段。");
        assertThat(savedChunks.getAllValues()).extracting(KnowledgeChunk::getMilvusId)
            .containsExactly("1:1:0");

        ArgumentCaptor<TextSegment> segments = ArgumentCaptor.forClass(TextSegment.class);
        verify(model).embed(segments.capture());
        assertThat(segments.getAllValues()).extracting(TextSegment::text)
            .containsExactly("第一段。\n\n第二段。");
        assertThat(segments.getAllValues().get(0).metadata().toMap())
            .containsExactlyInAnyOrderEntriesOf(Map.of(
                "chunkId", "1:1:0",
                "documentId", "1",
                "version", "1",
                "approvalStatus", "APPROVED",
                "title", "标题"
            ));

        ArgumentCaptor<String> vectorIds = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.captor();
        verify(store).upsert(vectorIds.capture(), any(float[].class), metadata.capture());
        assertThat(vectorIds.getAllValues()).containsExactly("1:1:0");
        assertThat(metadata.getAllValues().get(0)).containsEntry("chunkId", "1:1:0");
    }

    @Test
    void indexesDepartmentMetadataWhenDocumentBelongsToDepartment() {
        ReflectionTestUtils.setField(document, "departmentId", 7L);

        KnowledgeView view = service().approveAndIndex(1L);

        assertThat(view.departmentId()).isEqualTo(7L);
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.captor();
        verify(store).upsert(eq("1:1:0"), any(float[].class), metadata.capture());
        assertThat(metadata.getValue()).containsEntry("departmentId", "7");
    }

    @Test
    void deletesStoredVectorsAndChunkRowsBeforeReindexing() {
        when(chunks.findByDocumentIdOrderByChunkIndexAsc(1L)).thenReturn(List.of(
            new KnowledgeChunk(1L, 0, "旧内容", "old-vector"),
            new KnowledgeChunk(1L, 1, "未索引内容", null)
        ));

        service().approveAndIndex(1L);

        InOrder order = inOrder(store, chunks);
        order.verify(store).delete(List.of("old-vector"));
        order.verify(chunks).deleteByDocumentId(1L);
        order.verify(chunks).save(any(KnowledgeChunk.class));
    }

    @Test
    void partialUpsertFailureCleansAllNewVectorsAndReturnsStable503() {
        ReflectionTestUtils.setField(document, "content",
            "第一段。\n\n" + "A".repeat(120) + "\n\n" + "B".repeat(700));
        doThrow(new RuntimeException("milvus down"))
            .when(store).upsert(eq("1:1:1"), any(float[].class), anyMap());

        assertThatThrownBy(() -> service().approveAndIndex(1L))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(document.getStatus()).isEqualTo(KnowledgeStatus.DRAFT);
        verify(documents, never()).save(any());
        verify(transactions).rollback(transaction);
        ArgumentCaptor<Collection<String>> deleted = ArgumentCaptor.captor();
        verify(store).delete(deleted.capture());
        assertThat(deleted.getValue()).containsExactly("1:1:0", "1:1:1");
    }

    @Test
    void cleanupFailureDoesNotReplaceTheStable503() {
        doThrow(new RuntimeException("milvus down"))
            .when(store).upsert(any(String.class), any(float[].class), anyMap());
        doThrow(new RuntimeException("cleanup down")).when(store).delete(anyCollection());

        assertThatThrownBy(() -> service().approveAndIndex(1L))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(document.getStatus()).isEqualTo(KnowledgeStatus.DRAFT);
        verify(documents, never()).save(any());
        verify(store).delete(anyCollection());
    }

    @Test
    void initialRepositoryFailureReturnsStable503() {
        when(documents.findByIdForUpdate(1L)).thenThrow(new RuntimeException("database down"));

        assertThatThrownBy(() -> service().approveAndIndex(1L))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);

        verify(transactions).rollback(transaction);
        verifyNoInteractions(chunks, model, store);
    }

    @Test
    void missingDocumentReturns404WithoutSideEffects() {
        when(documents.findByIdForUpdate(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().approveAndIndex(1L))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
        verifyNoInteractions(chunks, model, store);
    }

    @Test
    void approvedDocumentCannotBeIndexedAgain() {
        document.approve(Instant.parse("2026-01-01T00:00:00Z"));

        assertThatThrownBy(() -> service().approveAndIndex(1L))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.NOT_FOUND);
        verifyNoInteractions(chunks, model, store);
    }

    @Test
    void approvalPersistenceFailureRestoresDraftAndCleansVectors() {
        when(documents.save(any(KnowledgeDocument.class))).thenThrow(new RuntimeException("database down"));

        assertThatThrownBy(() -> service().approveAndIndex(1L))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(document.getStatus()).isEqualTo(KnowledgeStatus.DRAFT);
        assertThat(document.getApprovedAt()).isNull();
        verify(transactions).rollback(transaction);
        ArgumentCaptor<Collection<String>> deleted = ArgumentCaptor.captor();
        verify(store).delete(deleted.capture());
        assertThat(deleted.getValue()).containsExactly("1:1:0");
    }

    @Test
    void commitFailureRestoresDraftAndCleansVectors() {
        doThrow(new RuntimeException("commit failed")).when(transactions).commit(transaction);

        assertThatThrownBy(() -> service().approveAndIndex(1L))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(document.getStatus()).isEqualTo(KnowledgeStatus.DRAFT);
        assertThat(document.getApprovedAt()).isNull();
        ArgumentCaptor<Collection<String>> deleted = ArgumentCaptor.captor();
        verify(store).delete(deleted.capture());
        assertThat(deleted.getValue()).containsExactly("1:1:0");
    }

    @Test
    void archiveInitialRepositoryFailureReturnsStable503() {
        when(documents.findByIdForUpdate(1L)).thenThrow(new RuntimeException("database down"));

        assertThatThrownBy(() -> service().archive(1L))
            .isInstanceOf(ResponseStatusException.class)
            .hasFieldOrPropertyWithValue("statusCode", HttpStatus.SERVICE_UNAVAILABLE);

        verify(transactions).rollback(transaction);
        verifyNoInteractions(chunks, model, store);
    }

    @Test
    void archiveDeletesVectorsBeforeChangingStatus() {
        document.approve(Instant.parse("2026-01-01T00:00:00Z"));
        when(chunks.findByDocumentIdOrderByChunkIndexAsc(1L)).thenReturn(List.of(
            new KnowledgeChunk(1L, 0, "第一段。", "1:1:0"),
            new KnowledgeChunk(1L, 1, "第二段。", "1:1:1")
        ));

        KnowledgeView view = service().archive(1L);

        InOrder order = inOrder(store, documents);
        order.verify(store).delete(List.of("1:1:0", "1:1:1"));
        order.verify(documents).save(document);
        assertThat(document.getStatus()).isEqualTo(KnowledgeStatus.ARCHIVED);
        assertThat(view.status()).isEqualTo(KnowledgeStatus.ARCHIVED);
    }

    private KnowledgeIndexService service() {
        return new KnowledgeIndexService(documents, chunks, model, store, transactions);
    }
}
