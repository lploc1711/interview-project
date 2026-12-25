package com.insurpay.order.controller;

import com.insurpay.order.config.RabbitMqProducerConfig;
import com.insurpay.order.domain.OutboxEventEntity;
import com.insurpay.order.domain.PaymentEntity;
import com.insurpay.order.dto.PaymentCompletedEventV1;
import com.insurpay.order.dto.PaymentCompletedEventV2;
import com.insurpay.order.dto.ProductType;
import com.insurpay.order.repository.OutboxEventRepository;
import com.insurpay.order.repository.PaymentEntityRepository;
import com.insurpay.order.service.CheckoutService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Phase 3 lab endpoints for inspecting payments, outbox events, and triggering
 * broker outages, duplicate deliveries, and v2 schema events.
 */
@RestController
@RequestMapping("/api/v1/lab/phase3")
public class Phase3LabController {

    private final PaymentEntityRepository paymentRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final CheckoutService checkoutService;
    private final RabbitTemplate rabbitTemplate;

    public Phase3LabController(
            PaymentEntityRepository paymentRepository,
            OutboxEventRepository outboxEventRepository,
            CheckoutService checkoutService,
            RabbitTemplate rabbitTemplate
    ) {
        this.paymentRepository = paymentRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.checkoutService = checkoutService;
        this.rabbitTemplate = rabbitTemplate;
    }

    @GetMapping("/outbox")
    public ResponseEntity<Map<String, Object>> getOutboxEvents(@RequestParam UUID policyId) {
        List<OutboxEventEntity> events = outboxEventRepository.findByAggregateIdOrderByCreatedAtAsc(policyId);
        List<Map<String, Object>> rows = events.stream().map(e -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("eventId", e.getEventId());
            m.put("status", e.getStatus());
            m.put("retryCount", e.getRetryCount());
            m.put("lastError", e.getLastError());
            m.put("createdAt", e.getCreatedAt());
            m.put("publishedAt", e.getPublishedAt());
            return m;
        }).toList();
        return ResponseEntity.ok(Map.of(
                "policyId", policyId,
                "outboxCount", events.size(),
                "events", rows
        ));
    }

    @GetMapping("/payments")
    public ResponseEntity<Map<String, Object>> getPaymentsByIdempotencyKey(@RequestParam String idempotencyKey) {
        List<PaymentEntity> payments = paymentRepository.findByIdempotencyKeyOrderByCreatedAtAsc(idempotencyKey);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("idempotencyKey", idempotencyKey);
        result.put("paymentCountInDb", payments.size());
        result.put("policyIds", payments.stream().map(PaymentEntity::getPolicyId).toList());
        result.put("paymentIds", payments.stream().map(PaymentEntity::getId).toList());
        result.put("totalChargedAmount", payments.stream()
                .map(PaymentEntity::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        return ResponseEntity.ok(result);
    }

    @PostMapping("/chaos/broker-failure")
    public ResponseEntity<Map<String, Object>> toggleBrokerFailure(@RequestParam boolean enabled) {
        checkoutService.setSimulateBrokerFailure(enabled);
        return ResponseEntity.ok(Map.of("simulateBrokerFailure", checkoutService.isSimulateBrokerFailure()));
    }

    /**
     * Simulates RabbitMQ at-least-once redelivery by publishing the EXACT same eventId twice.
     */
    @PostMapping("/publish-duplicate")
    public ResponseEntity<Map<String, Object>> publishDuplicateEvent(@AuthenticationPrincipal Jwt jwt) {
        UUID eventId = UUID.randomUUID();
        UUID policyId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        PaymentCompletedEventV1 event = new PaymentCompletedEventV1(
                eventId,
                1,
                policyId,
                paymentId,
                jwt.getSubject(),
                ProductType.AUTO,
                new BigDecimal("650.00"),
                "USD",
                Instant.now()
        );

        rabbitTemplate.convertAndSend(RabbitMqProducerConfig.EVENTS_EXCHANGE, RabbitMqProducerConfig.ROUTING_KEY_V1, event);
        rabbitTemplate.convertAndSend(RabbitMqProducerConfig.EVENTS_EXCHANGE, RabbitMqProducerConfig.ROUTING_KEY_V1, event);

        return ResponseEntity.ok(Map.of(
                "eventId", eventId,
                "policyId", policyId,
                "publishedCount", 2
        ));
    }

    /**
     * Publishes a v2 event containing new fields (currencyRate, settlementCurrency)
     * to demonstrate how strict v1 deserialization breaks without backward-compatible versioning.
     */
    @PostMapping("/publish-v2")
    public ResponseEntity<Map<String, Object>> publishV2Event(@AuthenticationPrincipal Jwt jwt) {
        UUID eventId = UUID.randomUUID();
        UUID policyId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        PaymentCompletedEventV2 eventV2 = new PaymentCompletedEventV2(
                eventId,
                2,
                policyId,
                paymentId,
                jwt.getSubject(),
                ProductType.TRAVEL,
                new BigDecimal("195.00"),
                "USD",
                new BigDecimal("0.92"),
                "EUR",
                Instant.now()
        );

        rabbitTemplate.convertAndSend(RabbitMqProducerConfig.EVENTS_EXCHANGE, RabbitMqProducerConfig.ROUTING_KEY_V2, eventV2);

        return ResponseEntity.ok(Map.of(
                "eventId", eventId,
                "policyId", policyId,
                "schemaVersion", 2,
                "newFields", List.of("currencyRate", "settlementCurrency")
        ));
    }
}
