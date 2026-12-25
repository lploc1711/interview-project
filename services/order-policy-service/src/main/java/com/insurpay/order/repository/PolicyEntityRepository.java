package com.insurpay.order.repository;

import com.insurpay.order.domain.PolicyEntity;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PolicyEntityRepository extends JpaRepository<PolicyEntity, UUID> {
}
