package com.insurpay.order.repository;

import com.insurpay.order.domain.PromoQuota;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PromoQuotaRepository extends JpaRepository<PromoQuota, UUID> {
    Optional<PromoQuota> findByCode(String code);
}
