package com.insurpay.order.domain;

import com.insurpay.order.dto.ProductType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "policies", schema = "orders")
public class PolicyEntity {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, length = 20)
    private ProductType productType;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "premium_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal premiumAmount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PolicyEntity() {
    }

    public PolicyEntity(UUID id, String userId, ProductType productType, String status, BigDecimal premiumAmount, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.productType = productType;
        this.status = status;
        this.premiumAmount = premiumAmount;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getUserId() {
        return userId;
    }

    public ProductType getProductType() {
        return productType;
    }

    public String getStatus() {
        return status;
    }

    public BigDecimal getPremiumAmount() {
        return premiumAmount;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
