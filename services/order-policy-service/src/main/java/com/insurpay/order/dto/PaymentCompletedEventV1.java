package com.insurpay.order.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentCompletedEventV1(
        UUID eventId,
        int schemaVersion,
        UUID policyId,
        UUID paymentId,
        String userId,
        ProductType productType,
        BigDecimal amount,
        String currency,
        Instant occurredAt
) {
}
