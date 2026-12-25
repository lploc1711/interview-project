package com.insurpay.order.repository;

import com.insurpay.order.domain.PaymentEntity;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentEntityRepository extends JpaRepository<PaymentEntity, UUID> {
    List<PaymentEntity> findByIdempotencyKeyOrderByCreatedAtAsc(String idempotencyKey);
    List<PaymentEntity> findByPolicyId(UUID policyId);
}
