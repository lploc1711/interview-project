package com.insurpay.order.dto;

import java.time.Instant;

public record ApiErrorResponse(
        String code,
        String message,
        String correlationId,
        Instant timestamp
) {
}
