package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class MilvusKnowledgeStoreTest {
    private static final float[] VECTOR = {1.0f, 0.0f, 0.0f};

    @Test
    void closeBeforeInitializationIsIdempotentAndDoesNotConnect() {
        try (MockedConstruction<MilvusClientV2> clients = mockConstruction(MilvusClientV2.class)) {
            MilvusKnowledgeStore store = new MilvusKnowledgeStore("localhost", 19530, "unused", 3);

            store.close();
            store.close();

            assertThat(clients.constructed()).isEmpty();
        }
    }

    @Test
    void concurrentClientAccessAndCloseNeverReturnNullClient() throws Exception {
        try (MockedConstruction<MilvusClientV2> clients = mockConstruction(
            MilvusClientV2.class,
            (client, context) -> when(client.hasCollection(any(HasCollectionReq.class))).thenReturn(true))) {
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                for (int round = 0; round < 10_000; round++) {
                    MilvusKnowledgeStore store = new MilvusKnowledgeStore("localhost", 19530, "test", 3);
                    store.upsert("chunk", VECTOR, Map.of("approvalStatus", "APPROVED"));
                    CountDownLatch start = new CountDownLatch(1);
                    Future<?> operation = executor.submit(() -> {
                        start.await();
                        try {
                            store.upsert("chunk", VECTOR, Map.of("approvalStatus", "APPROVED"));
                        } catch (IllegalStateException expectedWhenAlreadyClosed) {
                            // Losing the race to close is a valid outcome.
                        }
                        return null;
                    });
                    Future<?> closer = executor.submit(() -> {
                        start.await();
                        store.close();
                        return null;
                    });
                    start.countDown();
                    operation.get(5, TimeUnit.SECONDS);
                    closer.get(5, TimeUnit.SECONDS);
                }
            } finally {
                executor.shutdownNow();
            }
            assertThat(clients.constructed()).hasSize(10_000);
        }
    }

    @Test
    void springShutdownClosesInitializedClientOnlyOnce() {
        try (MockedConstruction<MilvusClientV2> clients = mockConstruction(
            MilvusClientV2.class,
            (client, context) -> when(client.hasCollection(any(HasCollectionReq.class))).thenReturn(true))) {
            MilvusKnowledgeStore store = new MilvusKnowledgeStore("localhost", 19530, "test", 3);

            try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
                context.registerBean(MilvusKnowledgeStore.class, () -> store);
                context.refresh();
                store.upsert("chunk", VECTOR, Map.of("approvalStatus", "APPROVED"));
            }

            assertThat(clients.constructed()).hasSize(1);
            verify(clients.constructed().getFirst()).close();
            assertThatThrownBy(() -> store.upsert("chunk", VECTOR, Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");

            store.close();

            verify(clients.constructed().getFirst(), times(1)).close();
        }
    }
}
