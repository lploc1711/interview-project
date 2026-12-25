package com.insurpay.order.repository;

import com.insurpay.order.domain.IdempotencyKeyEntity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKeyEntity, UUID> {

    Optional<IdempotencyKeyEntity> findByUserIdAndIdempotencyKey(String userId, String idempotencyKey);

    @Modifying
    @Query(value = """
            INSERT INTO orders.idempotency_keys
                (id, user_id, idempotency_key, request_hash, status, created_at, updated_at)
            VALUES
                (:id, :userId, :idempotencyKey, :requestHash, 'IN_PROGRESS', now(), now())
            ON CONFLICT (user_id, idempotency_key) DO NOTHING
            """, nativeQuery = true)
    int tryInsertInProgress(
            @Param("id") UUID id,
            @Param("userId") String userId,
            @Param("idempotencyKey") String idempotencyKey,
            @Param("requestHash") String requestHash
    );
}
