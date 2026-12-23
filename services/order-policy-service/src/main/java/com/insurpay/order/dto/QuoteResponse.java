package com.insurpay.order.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record QuoteResponse(
        UUID quoteId,
        ProductType productType,
        BigDecimal coverageAmount,
        BigDecimal monthlyPremium,
        BigDecimal totalPremium,
        boolean promoApplied,
        Instant validUntil
) {
}
