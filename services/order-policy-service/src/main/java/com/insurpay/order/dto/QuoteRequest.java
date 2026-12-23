package com.insurpay.order.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record QuoteRequest(
        @NotNull ProductType productType,
        @NotNull @DecimalMin("1000.00") @DecimalMax("1000000.00") BigDecimal coverageAmount,
        @Min(18) @Max(99) int applicantAge,
        String promoCode
) {
}
