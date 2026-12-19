package com.healbo.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.support.HandoffTicket;
import com.healbo.support.HandoffTicketRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@DataJpaTest
@Testcontainers
class KnowledgePersistenceTest {
    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    @Autowired
    KnowledgeDocumentRepository documents;

    @Autowired
    KnowledgeChunkRepository chunks;

    @Autowired
    DepartmentRepository departments;

    @Autowired
    EntityManager entityManager;

    @Autowired
    HandoffTicketRepository handoffTickets;

    @Test
    void savesDocumentAndChunk() {
        KnowledgeDocument document = new KnowledgeDocument(
            "挂号规则", "rules.md", "周六可预约", "admin01", 1
        );
        documents.save(document);
        chunks.save(new KnowledgeChunk(document.getId(), 0, "周六可预约", "milvus-1"));
        entityManager.flush();
        entityManager.clear();

        assertThat(documents.findById(document.getId())).hasValueSatisfying(saved -> {
            assertThat(saved.getId()).isEqualTo(document.getId());
            assertThat(saved.getTitle()).isEqualTo("挂号规则");
            assertThat(saved.getSourceName()).isEqualTo("rules.md");
            assertThat(saved.getContent()).isEqualTo("周六可预约");
            assertThat(saved.getVersion()).isEqualTo(1);
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.DRAFT);
            assertThat(saved.getUploadedBy()).isEqualTo("admin01");
            assertThat(saved.getCreatedAt()).isNotNull();
            assertThat(saved.getApprovedAt()).isNull();
        });
        assertThat(chunks.findByDocumentIdOrderByChunkIndexAsc(document.getId()))
            .singleElement().satisfies(chunk -> {
                assertThat(chunk.getDocumentId()).isEqualTo(document.getId());
                assertThat(chunk.getChunkIndex()).isZero();
                assertThat(chunk.getContent()).isEqualTo("周六可预约");
                assertThat(chunk.getMilvusId()).isEqualTo("milvus-1");
                assertThat(chunk.getCreatedAt()).isNotNull();
            });
    }

    @Test
    void persistsOptionalDepartmentAndEnforcesForeignKey() {
        Department department = departments.save(new Department("内科", "内科说明"));
        KnowledgeDocument document = documents.save(new KnowledgeDocument(
            "挂号规则", "department.md", "周六可预约", "admin01", 1, department.getId()));
        entityManager.flush();
        entityManager.clear();

        assertThat(documents.findById(document.getId())).hasValueSatisfying(saved ->
            assertThat(saved.getDepartmentId()).isEqualTo(department.getId()));
        assertThatThrownBy(() -> {
            documents.save(new KnowledgeDocument(
                "无效科室", "invalid.md", "内容", "admin01", 1, 999999L));
            entityManager.flush();
        }).isInstanceOf(Exception.class);
    }

    @Test
    void findsDocumentsByStatusNewestFirstAndByIdAndStatus() {
        KnowledgeDocument older = document("older.md", Instant.parse("2026-01-01T00:00:00Z"));
        KnowledgeDocument newer = document("newer.md", Instant.parse("2026-01-02T00:00:00Z"));
        older.approve(Instant.parse("2026-01-01T01:00:00Z"));
        newer.approve(Instant.parse("2026-01-02T01:00:00Z"));
        documents.saveAll(List.of(older, newer));
        documents.save(document("draft.md", Instant.parse("2026-01-03T00:00:00Z")));
        entityManager.flush();
        entityManager.clear();

        assertThat(documents.findByStatusOrderByCreatedAtDesc(KnowledgeStatus.APPROVED))
            .extracting(KnowledgeDocument::getId)
            .containsExactly(newer.getId(), older.getId());
        assertThat(documents.findByIdAndStatus(newer.getId(), KnowledgeStatus.APPROVED))
            .hasValueSatisfying(found -> assertThat(found.getApprovedAt())
                .isEqualTo(Instant.parse("2026-01-02T01:00:00Z")));
        assertThat(documents.findByIdAndStatus(newer.getId(), KnowledgeStatus.DRAFT)).isEmpty();
    }

    @Test
    void archivesDocument() {
        KnowledgeDocument document = documents.save(document("archive.md", Instant.now()));
        document.approve(Instant.parse("2026-01-02T01:00:00Z"));
        documents.save(document);
        document.archive();
        documents.save(document);
        entityManager.flush();
        entityManager.clear();

        assertThat(documents.findById(document.getId())).hasValueSatisfying(saved -> {
            assertThat(saved.getStatus()).isEqualTo(KnowledgeStatus.ARCHIVED);
            assertThat(saved.getApprovedAt()).isEqualTo(Instant.parse("2026-01-02T01:00:00Z"));
        });
    }

    @Test
    void ordersChunksByIndexAndDeletesOnlyMatchingDocumentChunks() {
        KnowledgeDocument first = documents.save(document("first.md", Instant.now()));
        KnowledgeDocument second = documents.save(document("second.md", Instant.now()));
        chunks.saveAll(List.of(
            new KnowledgeChunk(first.getId(), 1, "第二段", null),
            new KnowledgeChunk(second.getId(), 0, "另一文档", null),
            new KnowledgeChunk(first.getId(), 0, "第一段", null)
        ));
        entityManager.flush();
        entityManager.clear();

        assertThat(chunks.findByDocumentIdOrderByChunkIndexAsc(first.getId()))
            .extracting(KnowledgeChunk::getContent)
            .containsExactly("第一段", "第二段");

        chunks.deleteByDocumentId(first.getId());
        entityManager.flush();
        entityManager.clear();

        assertThat(chunks.findByDocumentIdOrderByChunkIndexAsc(first.getId())).isEmpty();
        assertThat(chunks.findByDocumentIdOrderByChunkIndexAsc(second.getId()))
            .singleElement()
            .extracting(KnowledgeChunk::getContent)
            .isEqualTo("另一文档");
    }

    @Test
    void createsHandoffTicketSchemaWithOpenAndResolvedStatuses() {
        entityManager.createNativeQuery(
            "INSERT INTO handoff_ticket "
                + "(patient_id, conversation_id, reason, status, resolved_at) "
                + "VALUES ('synthetic-patient-001', 'synthetic-conversation-001', "
                + "'人工协助', 'OPEN', NULL)"
        ).executeUpdate();
        entityManager.createNativeQuery(
            "INSERT INTO handoff_ticket "
                + "(patient_id, conversation_id, reason, status, resolved_at) "
                + "VALUES ('synthetic-patient-002', NULL, '人工协助', 'RESOLVED', "
                + "CURRENT_TIMESTAMP)"
        ).executeUpdate();
        entityManager.flush();
        entityManager.clear();

        List<?> statuses = entityManager.createNativeQuery(
            "SELECT status FROM handoff_ticket ORDER BY id"
        ).getResultList();
        assertThat(statuses).extracting(Object::toString).containsExactly("OPEN", "RESOLVED");
    }

    @Test
    void persistsHandoffTicketEntityAndResolutionState() {
        HandoffTicket ticket = handoffTickets.save(
            new HandoffTicket("synthetic-patient", "synthetic-conversation", "MODEL_FAILURE_AFTER_RETRY"));
        entityManager.flush();
        entityManager.clear();

        HandoffTicket saved = handoffTickets.findById(ticket.getId()).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(HandoffTicket.Status.OPEN);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getResolvedAt()).isNull();
        saved.resolve("admin-synthetic", HandoffTicket.Resolution.REFERRED);
        handoffTickets.save(saved);
        entityManager.flush();
        entityManager.clear();

        HandoffTicket resolved = handoffTickets.findById(ticket.getId()).orElseThrow();
        assertThat(resolved.getStatus()).isEqualTo(HandoffTicket.Status.RESOLVED);
        assertThat(resolved.getResolvedAt()).isNotNull();
        assertThat(resolved.getResolvedBy()).isEqualTo("admin-synthetic");
        assertThat(resolved.getResolution()).isEqualTo(HandoffTicket.Resolution.REFERRED);
    }

    @Test
    void mapsPersistedDocumentToKnowledgeView() {
        KnowledgeDocument document = documents.save(document("view.md", Instant.now()));
        document.approve(Instant.parse("2026-01-02T01:00:00Z"));
        documents.save(document);
        entityManager.flush();
        entityManager.clear();

        KnowledgeDocument saved = documents.findById(document.getId()).orElseThrow();
        KnowledgeView view = KnowledgeView.from(saved);

        assertThat(view.id()).isEqualTo(saved.getId());
        assertThat(view.title()).isEqualTo(saved.getTitle());
        assertThat(view.sourceName()).isEqualTo(saved.getSourceName());
        assertThat(view.content()).isEqualTo(saved.getContent());
        assertThat(view.version()).isEqualTo(saved.getVersion());
        assertThat(view.status()).isEqualTo(KnowledgeStatus.APPROVED);
        assertThat(view.uploadedBy()).isEqualTo(saved.getUploadedBy());
        assertThat(view.createdAt()).isEqualTo(saved.getCreatedAt());
        assertThat(view.approvedAt()).isEqualTo(saved.getApprovedAt());
    }

    private KnowledgeDocument document(String sourceName, Instant createdAt) {
        KnowledgeDocument document = new KnowledgeDocument(
            "挂号规则", sourceName, "周六可预约", "admin01", 1
        );
        ReflectionTestUtils.setField(document, "createdAt", createdAt);
        return document;
    }
}
