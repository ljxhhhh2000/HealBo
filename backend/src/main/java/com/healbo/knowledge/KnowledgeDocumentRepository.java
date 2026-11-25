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

    Optional<KnowledgeDocument> findFirstBySourceNameOrderByVersionDesc(String sourceName);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select document from KnowledgeDocument document where document.id = :id")
    Optional<KnowledgeDocument> findByIdForUpdate(@Param("id") Long id);
}
