package com.insurpay.order.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.insurpay.order.domain.IdempotencyKeyEntity;
import com.insurpay.order.dto.CheckoutRequest;
import com.insurpay.order.dto.CheckoutResponse;
import com.insurpay.order.exception.IdempotencyInFlightException;
import com.insurpay.order.exception.IdempotencyPayloadMismatchException;
import com.insurpay.order.repository.IdempotencyKeyRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 3B (FIX 1): Database-backed Idempotency-Key state machine:
 *   NEW -> IN_PROGRESS -> COMPLETED (cached response returned on duplicate retries)
 *   Same key + different SHA-256 request_hash -> 422 IDEMPOTENCY_PAYLOAD_MISMATCH
 *   Same key while IN_PROGRESS -> 409 IDEMPOTENCY_IN_PROGRESS
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_FAILED = "FAILED";

    private final IdempotencyKeyRepository repository;
    private final ObjectMapper objectMapper;

    public record ClaimResult(boolean acquired, CheckoutResponse cachedResponse) {
        public static ClaimResult acquiredNew() {
            return new ClaimResult(true, null);
        }

        public static ClaimResult fromCache(CheckoutResponse cached) {
            return new ClaimResult(false, cached);
        }

        public boolean isCached() {
            return !acquired && cachedResponse != null;
        }
    }

    public IdempotencyService(IdempotencyKeyRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public String computeRequestHash(CheckoutRequest request) {
        String normalizedPromo = request.promoCode() == null ? "" : request.promoCode().trim().toUpperCase();
        String canonical = String.join("|",
                String.valueOf(request.productType()),
                request.coverageAmount().stripTrailingZeros().toPlainString(),
                String.valueOf(request.applicantAge()),
                normalizedPromo
        );
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    /**
     * Atomically claims (userId, idempotencyKey) using INSERT ... ON CONFLICT DO NOTHING.
     * Runs in REQUIRES_NEW so the IN_PROGRESS lock commits immediately before checkout executes.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ClaimResult claimOrGetCached(String userId, String idempotencyKey, String requestHash) {
        int inserted = repository.tryInsertInProgress(UUID.randomUUID(), userId, idempotencyKey, requestHash);
        if (inserted == 1) {
            return ClaimResult.acquiredNew();
        }

        IdempotencyKeyEntity existing = repository.findByUserIdAndIdempotencyKey(userId, idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("Idempotency row vanished for key=" + idempotencyKey));

        if (!existing.getRequestHash().equals(requestHash)) {
            log.warn("Idempotency payload mismatch user={} key={}", userId, idempotencyKey);
            throw new IdempotencyPayloadMismatchException(idempotencyKey);
        }

        if (STATUS_COMPLETED.equals(existing.getStatus())) {
            CheckoutResponse cached = deserializeResponse(existing.getResponseBody());
            log.info("Idempotency HIT user={} key={} -> returning cached policyId={}",
                    userId, idempotencyKey, cached.policyId());
            return ClaimResult.fromCache(cached);
        }

        if (STATUS_IN_PROGRESS.equals(existing.getStatus())) {
            log.warn("Idempotency IN_PROGRESS conflict user={} key={}", userId, idempotencyKey);
            throw new IdempotencyInFlightException(idempotencyKey);
        }

        // Previous attempt FAILED before DB commit -> allow safe retry
        existing.setStatus(STATUS_IN_PROGRESS);
        existing.setUpdatedAt(Instant.now());
        repository.save(existing);
        return ClaimResult.acquiredNew();
    }

    /**
     * Marks the idempotency record COMPLETED inside the caller's checkout transaction so
     * policies, payments, and cached response commit atomically together.
     */
    public void markCompletedInCurrentTx(String userId, String idempotencyKey, int httpStatus, CheckoutResponse response) {
        IdempotencyKeyEntity entity = repository.findByUserIdAndIdempotencyKey(userId, idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("Missing IN_PROGRESS idempotency key=" + idempotencyKey));
        entity.setStatus(STATUS_COMPLETED);
        entity.setHttpStatus(httpStatus);
        entity.setResponseBody(serializeResponse(response));
        entity.setUpdatedAt(Instant.now());
        repository.save(entity);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(String userId, String idempotencyKey) {
        repository.findByUserIdAndIdempotencyKey(userId, idempotencyKey).ifPresent(entity -> {
            if (STATUS_IN_PROGRESS.equals(entity.getStatus())) {
                entity.setStatus(STATUS_FAILED);
                entity.setUpdatedAt(Instant.now());
                repository.save(entity);
            }
        });
    }

    private String serializeResponse(CheckoutResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize cached CheckoutResponse", ex);
        }
    }

    private CheckoutResponse deserializeResponse(String json) {
        try {
            return objectMapper.readValue(json, CheckoutResponse.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize cached CheckoutResponse", ex);
        }
    }
}
