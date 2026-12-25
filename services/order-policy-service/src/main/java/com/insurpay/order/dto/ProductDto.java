package com.insurpay.order.dto;

import com.insurpay.order.domain.Product;
import java.math.BigDecimal;
import java.util.UUID;

public record ProductDto(
        UUID id,
        String code,
        String name,
        ProductType productType,
        BigDecimal baseAnnualRate,
        String description
) {
    public static ProductDto from(Product entity) {
        return new ProductDto(
                entity.getId(),
                entity.getCode(),
                entity.getName(),
                entity.getProductType(),
                entity.getBaseAnnualRate(),
                entity.getDescription()
        );
    }
}
