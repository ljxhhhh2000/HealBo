package com.healbo.booking;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    @Query("""
        select audit from AuditLog audit
        where (:action is null or audit.action = :action)
          and (:from is null or audit.createdAt >= :from)
          and (:to is null or audit.createdAt <= :to)
        order by audit.createdAt desc, audit.id desc
        """)
    List<AuditLog> findLatest(
        @Param("action") String action,
        @Param("from") Instant from,
        @Param("to") Instant to,
        Pageable pageable
    );

    default List<AuditLog> findLatest(String action, Instant from, Instant to) {
        return findLatest(action, from, to, PageRequest.of(0, 200));
    }
}
