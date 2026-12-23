package com.insurpay.order.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CheckoutResponse(
        UUID policyId,
        String userId,
        ProductType productType,
        String status,
        BigDecimal totalPremium,
        String idempotencyKey,
        String correlationId,
        Instant createdAt
) {
}
