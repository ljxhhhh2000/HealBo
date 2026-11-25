package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MilvusKnowledgeStoreIT {
    private static final String HOST = System.getenv().getOrDefault("MILVUS_HOST", "localhost");
    private static final int PORT = Integer.parseInt(System.getenv().getOrDefault("MILVUS_PORT", "19530"));
    private static final int DIMENSION = 3;

    @Test
    void upsertsSearchesFiltersAndDeletesSyntheticKnowledge() {
        MilvusKnowledgeStore store = new MilvusKnowledgeStore(HOST, PORT, "healbo_knowledge", DIMENSION);
        String prefix = "task1-it-" + UUID.randomUUID();
        String approved = prefix + "-approved";
        String otherDepartment = prefix + "-other-department";
        String draft = prefix + "-draft";
        float[] vector = {1.0f, 0.0f, 0.0f};

        try {
            store.upsert(approved, vector, Map.of("approvalStatus", "APPROVED", "departmentId", "42"));
            store.upsert(otherDepartment, vector, Map.of("approvalStatus", "APPROVED", "departmentId", "7"));
            store.upsert(draft, vector, Map.of("approvalStatus", "DRAFT", "departmentId", "42"));

            List<MilvusKnowledgeStore.VectorMatch> departmentMatches = store.search(vector, 10, 42L);
            assertThat(departmentMatches).extracting(MilvusKnowledgeStore.VectorMatch::chunkId)
                .containsExactly(approved);

            List<MilvusKnowledgeStore.VectorMatch> approvedMatches = store.search(vector, 10, null);
            assertThat(approvedMatches).extracting(MilvusKnowledgeStore.VectorMatch::chunkId)
                .containsExactlyInAnyOrder(approved, otherDepartment);

            store.delete(List.of(approved, otherDepartment, draft));

            assertThat(store.search(vector, 10, null))
                .extracting(MilvusKnowledgeStore.VectorMatch::chunkId)
                .doesNotContain(approved, otherDepartment, draft);
        } finally {
            store.delete(List.of(approved, otherDepartment, draft));
        }
    }

    @Test
    void rejectsWrongVectorDimensionBeforeConnecting() {
        MilvusKnowledgeStore store = new MilvusKnowledgeStore("127.0.0.1", 1, "unused", DIMENSION);

        assertThatThrownBy(() -> store.upsert("wrong-size", new float[] {1.0f, 0.0f}, Map.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("dimension");
        assertThatThrownBy(() -> store.search(new float[] {1.0f, 0.0f}, 1, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("dimension");
    }
}
