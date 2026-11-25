package com.healbo.knowledge;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KnowledgeDocumentRepository extends JpaRepository<KnowledgeDocument, Long> {
    List<KnowledgeDocument> findByStatusOrderByCreatedAtDesc(KnowledgeStatus status);

    Optional<KnowledgeDocument> findByIdAndStatus(Long id, KnowledgeStatus status);
}
