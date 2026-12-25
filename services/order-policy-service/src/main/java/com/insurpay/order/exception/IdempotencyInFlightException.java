package com.insurpay.order.exception;

public class IdempotencyInFlightException extends RuntimeException {
    public IdempotencyInFlightException(String idempotencyKey) {
        super("A checkout request with Idempotency-Key '" + idempotencyKey + "' is currently in progress");
    }
}
