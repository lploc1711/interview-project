package com.insurpay.fulfillment.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Phase 3B (FIX 4): Backward- & forward-compatible event envelope.
 * - Tolerates v1 payloads (currencyRate/settlementCurrency absent -> null -> upcasted with defaults)
 * - Tolerates v2 payloads (currencyRate/settlementCurrency present)
 * - Tolerates future v3+ payloads via @JsonIgnoreProperties(ignoreUnknown = true)
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PaymentCompletedEventEnvelope(
        UUID eventId,
        Integer schemaVersion,
        UUID policyId,
        UUID paymentId,
        String userId,
        String productType,
        BigDecimal amount,
        String currency,
        BigDecimal currencyRate,
        String settlementCurrency,
        Instant occurredAt
) {
}
