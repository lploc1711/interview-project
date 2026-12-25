package com.insurpay.order.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Evolved v2 schema adding currencyRate and settlementCurrency.
 * In Phase 3A, publishing this breaks the naive strict v1 consumer in fulfillment-analytics-service.
 */
public record PaymentCompletedEventV2(
        UUID eventId,
        int schemaVersion,
        UUID policyId,
        UUID paymentId,
        String userId,
        ProductType productType,
        BigDecimal amount,
        String currency,
        BigDecimal currencyRate,
        String settlementCurrency,
        Instant occurredAt
) {
}
