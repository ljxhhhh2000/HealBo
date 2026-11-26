package com.healbo.booking;

import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdempotencyRepository extends JpaRepository<IdempotencyRecord, Long> {
    @Query("SELECT record FROM IdempotencyRecord record " +
        "WHERE record.userId = :userId AND record.idempotencyKey = :key " +
        "AND record.status = 'COMPLETED'")
    Optional<IdempotencyRecord> findCompletedByUserIdAndIdempotencyKey(
        @Param("userId") String userId, @Param("key") String key);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<IdempotencyRecord> findByUserIdAndIdempotencyKey(String userId, String key);

    default int insertIfAbsent(String userId, String key, String hash) {
        IdempotencyRecord.validateClaim(userId, key, hash);
        return insertNativeIfAbsent(userId, key, hash);
    }

    @Modifying
    @Query(value = "INSERT IGNORE INTO idempotency_record " +
        "(user_id, idempotency_key, request_hash, status, created_at, updated_at) " +
        "VALUES (:userId, :key, :hash, 'PROCESSING', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
        nativeQuery = true)
    int insertNativeIfAbsent(@Param("userId") String userId,
                             @Param("key") String key,
                             @Param("hash") String hash);
}
