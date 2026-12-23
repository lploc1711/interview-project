package com.insurpay.order.service;

import com.insurpay.order.dto.ProductType;
import com.insurpay.order.dto.QuoteRequest;
import com.insurpay.order.dto.QuoteResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class QuotePricingService {

    private static final Map<ProductType, BigDecimal> BASE_ANNUAL_RATES = Map.of(
            ProductType.HEALTH, new BigDecimal("0.018"),
            ProductType.AUTO, new BigDecimal("0.025"),
            ProductType.TRAVEL, new BigDecimal("0.012")
    );

    private static final String PROMO_CODE = "DISCOVER20";
    private static final BigDecimal PROMO_MULTIPLIER = new BigDecimal("0.80");

    public QuoteResponse calculateQuote(QuoteRequest request) {
        BigDecimal baseRate = BASE_ANNUAL_RATES.get(request.productType());
        BigDecimal ageFactor = resolveAgeFactor(request.applicantAge());

        BigDecimal annualPremium = request.coverageAmount()
                .multiply(baseRate)
                .multiply(ageFactor);

        boolean promoApplied = request.promoCode() != null
                && PROMO_CODE.equalsIgnoreCase(request.promoCode().trim());

        if (promoApplied) {
            annualPremium = annualPremium.multiply(PROMO_MULTIPLIER);
        }

        BigDecimal totalPremium = annualPremium.setScale(2, RoundingMode.HALF_UP);
        BigDecimal monthlyPremium = totalPremium.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);

        return new QuoteResponse(
                UUID.randomUUID(),
                request.productType(),
                request.coverageAmount(),
                monthlyPremium,
                totalPremium,
                promoApplied,
                Instant.now().plus(24, ChronoUnit.HOURS)
        );
    }

    private BigDecimal resolveAgeFactor(int age) {
        if (age < 30) {
            return new BigDecimal("0.95");
        }
        if (age <= 50) {
            return new BigDecimal("1.10");
        }
        return new BigDecimal("1.45");
    }
}
