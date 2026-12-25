package com.insurpay.order.controller;

import com.insurpay.order.config.CorrelationIdFilter;
import com.insurpay.order.dto.ApiErrorResponse;
import com.insurpay.order.exception.IdempotencyInFlightException;
import com.insurpay.order.exception.IdempotencyPayloadMismatchException;
import com.insurpay.order.exception.PromoExhaustedException;
import java.time.Instant;
import java.util.stream.Collectors;
import org.slf4j.MDC;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(IdempotencyPayloadMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleIdempotencyPayloadMismatch(IdempotencyPayloadMismatchException ex) {
        return build(HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_PAYLOAD_MISMATCH", ex.getMessage());
    }

    @ExceptionHandler(IdempotencyInFlightException.class)
    public ResponseEntity<ApiErrorResponse> handleIdempotencyInFlight(IdempotencyInFlightException ex) {
        return build(HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", ex.getMessage());
    }

    @ExceptionHandler(PromoExhaustedException.class)
    public ResponseEntity<ApiErrorResponse> handlePromoExhausted(PromoExhaustedException ex) {
        return build(HttpStatus.CONFLICT, "PROMO_EXHAUSTED", ex.getMessage());
    }

    @ExceptionHandler(TaskRejectedException.class)
    public ResponseEntity<ApiErrorResponse> handleTaskRejected(TaskRejectedException ex) {
        return build(HttpStatus.SERVICE_UNAVAILABLE, "THREAD_POOL_EXHAUSTED", ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", details);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingHeader(MissingRequestHeaderException ex) {
        return build(HttpStatus.BAD_REQUEST, "MISSING_HEADER", ex.getMessage());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        return build(HttpStatus.FORBIDDEN, "FORBIDDEN", "Insufficient permissions");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleGeneric(Exception ex) {
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", ex.getMessage());
    }

    private ResponseEntity<ApiErrorResponse> build(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ApiErrorResponse(
                code,
                message,
                MDC.get(CorrelationIdFilter.MDC_KEY),
                Instant.now()
        ));
    }
}
