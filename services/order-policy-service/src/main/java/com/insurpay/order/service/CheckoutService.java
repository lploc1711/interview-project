package com.insurpay.order.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.insurpay.order.config.RabbitMqProducerConfig;
import com.insurpay.order.domain.OutboxEventEntity;
import com.insurpay.order.domain.PaymentEntity;
import com.insurpay.order.domain.PolicyEntity;
import com.insurpay.order.dto.CheckoutRequest;
import com.insurpay.order.dto.CheckoutResponse;
import com.insurpay.order.dto.PaymentCompletedEventV1;
import com.insurpay.order.dto.QuoteRequest;
import com.insurpay.order.dto.QuoteResponse;
import com.insurpay.order.repository.OutboxEventRepository;
import com.insurpay.order.repository.PaymentEntityRepository;
import com.insurpay.order.repository.PolicyEntityRepository;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Phase 3B (FIX 1 + FIX 2 APPLIED):
 * 1) Idempotency Keys: orders.idempotency_keys prevents double charges & payload tampering (422).
 * 2) Transactional Outbox: policies + payments + outbox_events + idempotency_keys(COMPLETED)
 *    all commit atomically in ONE PostgreSQL transaction. OutboxPoller publishes asynchronously
 *    to RabbitMQ using FOR UPDATE SKIP LOCKED — zero dual-write event loss!
 */
@Service
public class CheckoutService {

    private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);

    private final QuotePricingService quotePricingService;
    private final IdempotencyService idempotencyService;
    private final PolicyEntityRepository policyRepository;
    private final PaymentEntityRepository paymentRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final AtomicBoolean simulateBrokerFailure = new AtomicBoolean(false);

    public CheckoutService(
            QuotePricingService quotePricingService,
            IdempotencyService idempotencyService,
            PolicyEntityRepository policyRepository,
            PaymentEntityRepository paymentRepository,
            OutboxEventRepository outboxEventRepository,
            TransactionTemplate transactionTemplate,
            ObjectMapper objectMapper
    ) {
        this.quotePricingService = quotePricingService;
        this.idempotencyService = idempotencyService;
        this.policyRepository = policyRepository;
        this.paymentRepository = paymentRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
    }

    public CheckoutResponse processCheckout(
            String userId,
            String idempotencyKey,
            String correlationId,
            CheckoutRequest request
    ) {
        String requestHash = idempotencyService.computeRequestHash(request);
        IdempotencyService.ClaimResult claim = idempotencyService.claimOrGetCached(userId, idempotencyKey, requestHash);
        if (claim.isCached()) {
            return claim.cachedResponse();
        }

        QuoteResponse quote = quotePricingService.calculateQuote(new QuoteRequest(
                request.productType(),
                request.coverageAmount(),
                request.applicantAge(),
                request.promoCode()
        ));

        UUID policyId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.now();

        CheckoutResponse response = new CheckoutResponse(
                policyId,
                userId,
                request.productType(),
                "PENDING",
                quote.totalPremium(),
                idempotencyKey,
                correlationId,
                now
        );

        PaymentCompletedEventV1 event = new PaymentCompletedEventV1(
                eventId,
                1,
                policyId,
                paymentId,
                userId,
                request.productType(),
                quote.totalPremium(),
                "USD",
                now
        );
        String eventJson = serializeEvent(event);

        // SINGLE ACID TRANSACTION: Policy + Payment + OutboxEvent(NEW) + IdempotencyKey(COMPLETED)
        try {
            transactionTemplate.executeWithoutResult(status -> {
                policyRepository.save(new PolicyEntity(
                        policyId,
                        userId,
                        request.productType(),
                        "PENDING",
                        quote.totalPremium(),
                        now
                ));
                paymentRepository.save(new PaymentEntity(
                        paymentId,
                        policyId,
                        userId,
                        request.productType(),
                        quote.totalPremium(),
                        "USD",
                        "PENDING",
                        idempotencyKey,
                        now
                ));
                outboxEventRepository.save(new OutboxEventEntity(
                        UUID.randomUUID(),
                        eventId,
                        "POLICY",
                        policyId,
                        "PaymentCompletedEvent",
                        RabbitMqProducerConfig.ROUTING_KEY_V1,
                        1,
                        eventJson,
                        null,
                        now
                ));
                idempotencyService.markCompletedInCurrentTx(
                        userId,
                        idempotencyKey,
                        HttpStatus.ACCEPTED.value(),
                        response
                );
            });
        } catch (RuntimeException ex) {
            idempotencyService.markFailed(userId, idempotencyKey);
            throw ex;
        }

        log.info("ATOMIC COMMIT policyId={} paymentId={} outboxEventId={} (status=NEW, zero dual-write)",
                policyId, paymentId, eventId);
        return response;
    }

    public void setSimulateBrokerFailure(boolean enabled) {
        simulateBrokerFailure.set(enabled);
        log.warn("Phase 3 chaos toggle simulateBrokerFailure={}", enabled);
    }

    public boolean isSimulateBrokerFailure() {
        return simulateBrokerFailure.get();
    }

    private String serializeEvent(PaymentCompletedEventV1 event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize PaymentCompletedEventV1", ex);
        }
    }
}
