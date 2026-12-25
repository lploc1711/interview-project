package com.insurpay.fulfillment.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Normalized internal v2 domain representation produced by PaymentEventUpcaster.
 */
public record NormalizedPaymentEvent(
        UUID eventId,
        int schemaVersion,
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
