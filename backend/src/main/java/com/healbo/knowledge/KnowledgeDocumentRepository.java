package com.healbo.knowledge;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface KnowledgeDocumentRepository extends JpaRepository<KnowledgeDocument, Long> {
    List<KnowledgeDocument> findByStatusOrderByCreatedAtDesc(KnowledgeStatus status);
    List<KnowledgeDocument> findAllByOrderByCreatedAtDesc();

    Optional<KnowledgeDocument> findByIdAndStatus(Long id, KnowledgeStatus status);

    Optional<KnowledgeDocument> findFirstBySourceNameAndDepartmentIdOrderByVersionDesc(
        String sourceName, Long departmentId);

    List<KnowledgeSummary> findAllProjectedByOrderByCreatedAtDescIdDesc();

    @Query("select document.sourceName from KnowledgeDocument document where document.id = :id")
    Optional<String> findSourceNameById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select document from KnowledgeDocument document where document.id = :id")
    Optional<KnowledgeDocument> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select document from KnowledgeDocument document where document.sourceName = :sourceName "
        + "order by document.version asc")
    List<KnowledgeDocument> findBySourceNameOrderByVersionAscForUpdate(
        @Param("sourceName") String sourceName);
}
