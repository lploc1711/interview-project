package com.insurpay.order.exception;

public class PromoExhaustedException extends RuntimeException {
    public PromoExhaustedException(String code) {
        super("Promo quota exhausted for code: " + code);
    }
}
