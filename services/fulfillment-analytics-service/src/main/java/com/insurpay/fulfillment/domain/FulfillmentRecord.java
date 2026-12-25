package com.insurpay.fulfillment.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "fulfillment_records", schema = "fulfillment")
public class FulfillmentRecord {

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(name = "policy_id", nullable = false)
    private UUID policyId;

    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    @Column(name = "product_type", nullable = false, length = 20)
    private String productType;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "schema_version", nullable = false)
    private int schemaVersion;

    @Column(nullable = false, length = 10)
    private String currency;

    @Column(name = "currency_rate", nullable = false, precision = 10, scale = 4)
    private BigDecimal currencyRate;

    @Column(name = "settlement_currency", nullable = false, length = 10)
    private String settlementCurrency;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected FulfillmentRecord() {
    }

    public FulfillmentRecord(
            UUID id,
            UUID eventId,
            UUID policyId,
            String userId,
            String productType,
            BigDecimal amount,
            String status,
            int schemaVersion,
            String currency,
            BigDecimal currencyRate,
            String settlementCurrency,
            Instant createdAt
    ) {
        this.id = id;
        this.eventId = eventId;
        this.policyId = policyId;
        this.userId = userId;
        this.productType = productType;
        this.amount = amount;
        this.status = status;
        this.schemaVersion = schemaVersion;
        this.currency = currency;
        this.currencyRate = currencyRate;
        this.settlementCurrency = settlementCurrency;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getEventId() {
        return eventId;
    }

    public UUID getPolicyId() {
        return policyId;
    }

    public String getUserId() {
        return userId;
    }

    public String getProductType() {
        return productType;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getStatus() {
        return status;
    }

    public int getSchemaVersion() {
        return schemaVersion;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getCurrencyRate() {
        return currencyRate;
    }

    public String getSettlementCurrency() {
        return settlementCurrency;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
