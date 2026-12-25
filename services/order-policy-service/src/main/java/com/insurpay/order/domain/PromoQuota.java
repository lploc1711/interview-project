package com.insurpay.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;

/**
 * Phase 2B (SOLUTION): Protected by JPA @Version optimistic locking.
 * Hibernate appends `WHERE id = ? AND version = ?` and increments `version` on every UPDATE.
 */
@Entity
@Table(name = "promo_quotas", schema = "orders")
public class PromoQuota {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 50)
    private String code;

    @Column(name = "discount_percent", nullable = false)
    private int discountPercent;

    @Column(name = "remaining_quota", nullable = false)
    private int remainingQuota;

    @Version
    @Column(nullable = false)
    private Long version;

    protected PromoQuota() {
    }

    public PromoQuota(UUID id, String code, int discountPercent, int remainingQuota) {
        this.id = id;
        this.code = code;
        this.discountPercent = discountPercent;
        this.remainingQuota = remainingQuota;
    }

    public UUID getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public int getDiscountPercent() {
        return discountPercent;
    }

    public int getRemainingQuota() {
        return remainingQuota;
    }

    public void setRemainingQuota(int remainingQuota) {
        this.remainingQuota = remainingQuota;
    }

    public Long getVersion() {
        return version;
    }
}
