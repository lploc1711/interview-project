package com.insurpay.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.insurpay.order.domain.IdempotencyKeyEntity;
import com.insurpay.order.dto.CheckoutRequest;
import com.insurpay.order.dto.CheckoutResponse;
import com.insurpay.order.dto.ProductType;
import com.insurpay.order.exception.IdempotencyInFlightException;
import com.insurpay.order.exception.IdempotencyPayloadMismatchException;
import com.insurpay.order.repository.IdempotencyKeyRepository;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IdempotencyServiceTest {

    private IdempotencyKeyRepository repository;
    private ObjectMapper objectMapper;
    private IdempotencyService service;

    @BeforeEach
    void setUp() {
        repository = mock(IdempotencyKeyRepository.class);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        service = new IdempotencyService(repository, objectMapper);
    }

    @Test
    void newKeyAcquiresLock() {
        CheckoutRequest req = new CheckoutRequest(null, ProductType.HEALTH, new BigDecimal("50000"), 32, "DISCOVER20");
        String hash = service.computeRequestHash(req);
        when(repository.tryInsertInProgress(any(), eq("user-1"), eq("key-1"), eq(hash))).thenReturn(1);

        var result = service.claimOrGetCached("user-1", "key-1", hash);

        assertThat(result.acquired()).isTrue();
        assertThat(result.isCached()).isFalse();
    }

    @Test
    void completedKeyReturnsCachedResponse() throws Exception {
        CheckoutRequest req = new CheckoutRequest(null, ProductType.HEALTH, new BigDecimal("50000"), 32, "DISCOVER20");
        String hash = service.computeRequestHash(req);
        UUID policyId = UUID.randomUUID();
        CheckoutResponse original = new CheckoutResponse(
                policyId, "user-1", ProductType.HEALTH, "PENDING",
                new BigDecimal("792.00"), "key-1", "corr-1", Instant.now()
        );

        IdempotencyKeyEntity existing = existingEntity("user-1", "key-1", hash, IdempotencyService.STATUS_COMPLETED,
                objectMapper.writeValueAsString(original));
        when(repository.tryInsertInProgress(any(), eq("user-1"), eq("key-1"), eq(hash))).thenReturn(0);
        when(repository.findByUserIdAndIdempotencyKey("user-1", "key-1")).thenReturn(Optional.of(existing));

        var result = service.claimOrGetCached("user-1", "key-1", hash);

        assertThat(result.isCached()).isTrue();
        assertThat(result.cachedResponse().policyId()).isEqualTo(policyId);
    }

    @Test
    void mismatchedPayloadHashThrows422Exception() throws Exception {
        String hashA = service.computeRequestHash(new CheckoutRequest(null, ProductType.HEALTH, new BigDecimal("50000"), 32, "DISCOVER20"));
        String hashB = service.computeRequestHash(new CheckoutRequest(null, ProductType.HEALTH, new BigDecimal("90000"), 32, "DISCOVER20"));

        IdempotencyKeyEntity existing = existingEntity("user-1", "key-1", hashA, IdempotencyService.STATUS_COMPLETED, "{}");
        when(repository.tryInsertInProgress(any(), eq("user-1"), eq("key-1"), eq(hashB))).thenReturn(0);
        when(repository.findByUserIdAndIdempotencyKey("user-1", "key-1")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.claimOrGetCached("user-1", "key-1", hashB))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
    }

    @Test
    void inFlightKeyThrows409Exception() throws Exception {
        String hash = service.computeRequestHash(new CheckoutRequest(null, ProductType.AUTO, new BigDecimal("25000"), 30, null));
        IdempotencyKeyEntity existing = existingEntity("user-1", "key-1", hash, IdempotencyService.STATUS_IN_PROGRESS, null);
        when(repository.tryInsertInProgress(any(), eq("user-1"), eq("key-1"), eq(hash))).thenReturn(0);
        when(repository.findByUserIdAndIdempotencyKey("user-1", "key-1")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.claimOrGetCached("user-1", "key-1", hash))
                .isInstanceOf(IdempotencyInFlightException.class);
    }

    private IdempotencyKeyEntity existingEntity(String userId, String key, String hash, String status, String body) throws Exception {
        var ctor = IdempotencyKeyEntity.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        IdempotencyKeyEntity entity = ctor.newInstance();
        setField(entity, "id", UUID.randomUUID());
        setField(entity, "userId", userId);
        setField(entity, "idempotencyKey", key);
        setField(entity, "requestHash", hash);
        entity.setStatus(status);
        entity.setResponseBody(body);
        return entity;
    }

    private void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}
