package com.insurpay.order.domain;

import com.insurpay.order.dto.ProductType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "products", schema = "orders")
public class Product {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, length = 20)
    private ProductType productType;

    @Column(name = "base_annual_rate", nullable = false, precision = 6, scale = 4)
    private BigDecimal baseAnnualRate;

    @Column(nullable = false)
    private String description;

    protected Product() {
    }

    public Product(UUID id, String code, String name, ProductType productType, BigDecimal baseAnnualRate, String description) {
        this.id = id;
        this.code = code;
        this.name = name;
        this.productType = productType;
        this.baseAnnualRate = baseAnnualRate;
        this.description = description;
    }

    public UUID getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public ProductType getProductType() {
        return productType;
    }

    public BigDecimal getBaseAnnualRate() {
        return baseAnnualRate;
    }

    public String getDescription() {
        return description;
    }
}
