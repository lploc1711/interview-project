package com.insurpay.order.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.UUID;

public record CheckoutRequest(
        UUID quoteId,
        @NotNull ProductType productType,
        @NotNull @DecimalMin("1000.00") BigDecimal coverageAmount,
        @Min(18) @Max(99) int applicantAge,
        String promoCode
) {
}
