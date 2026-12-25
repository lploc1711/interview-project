package com.insurpay.fulfillment.messaging;

import com.insurpay.fulfillment.config.RabbitMqConsumerConfig;
import com.insurpay.fulfillment.domain.FulfillmentRecord;
import com.insurpay.fulfillment.dto.NormalizedPaymentEvent;
import com.insurpay.fulfillment.repository.FulfillmentRecordRepository;
import com.insurpay.fulfillment.repository.InboxEventRepository;
import com.insurpay.fulfillment.service.FlakyGatewayService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 3B (ALL SOLUTIONS APPLIED):
 * 1) Backward-/forward-compatible event versioning (v1, v2, v3+) via PaymentEventUpcaster
 * 2) Idempotent Inbox (fulfillment.inbox_events ON CONFLICT DO NOTHING) in same @Transactional boundary
 * 3) Spring AMQP 3x exponential retry -> RejectAndDontRequeue -> DLX -> fulfillment.payment.dlq
 */
@Component
public class PaymentEventListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventListener.class);

    private final PaymentEventUpcaster upcaster;
    private final InboxEventRepository inboxEventRepository;
    private final FulfillmentRecordRepository recordRepository;
    private final FlakyGatewayService flakyGatewayService;

    private final AtomicLong processedCount = new AtomicLong(0);
    private final AtomicLong duplicateSkippedCount = new AtomicLong(0);
    private final AtomicLong failedAndLostCount = new AtomicLong(0);
    private final AtomicLong deserializationErrorCount = new AtomicLong(0);
    private final AtomicReference<String> lastError = new AtomicReference<>(null);

    public PaymentEventListener(
            PaymentEventUpcaster upcaster,
            InboxEventRepository inboxEventRepository,
            FulfillmentRecordRepository recordRepository,
            FlakyGatewayService flakyGatewayService
    ) {
        this.upcaster = upcaster;
        this.inboxEventRepository = inboxEventRepository;
        this.recordRepository = recordRepository;
        this.flakyGatewayService = flakyGatewayService;
    }

    @RabbitListener(queues = RabbitMqConsumerConfig.PAYMENT_QUEUE)
    @Transactional
    public void onPaymentCompleted(Message message) {
        String rawJson = new String(message.getBody(), StandardCharsets.UTF_8);
        NormalizedPaymentEvent event;
        try {
            event = upcaster.parseAndUpcast(rawJson);
        } catch (Exception ex) {
            deserializationErrorCount.incrementAndGet();
            failedAndLostCount.incrementAndGet();
            lastError.set(ex.getClass().getSimpleName() + ": " + ex.getMessage());
            log.error("Failed to parse PaymentCompletedEvent payload={}", rawJson, ex);
            throw ex;
        }

        // Atomic Inbox deduplication inside @Transactional (rolls back if gateway throws!)
        boolean isNewEvent = inboxEventRepository.tryRecordEvent(event.eventId(), "PaymentCompletedEvent");
        if (!isNewEvent) {
            long skipped = duplicateSkippedCount.incrementAndGet();
            log.info("INBOX DEDUPLICATED (#{})! Skipping already-processed eventId={} policyId={}",
                    skipped, event.eventId(), event.policyId());
            return;
        }

        try {
            flakyGatewayService.invokePolicyIssuerGateway(event.policyId().toString());
        } catch (RuntimeException ex) {
            failedAndLostCount.incrementAndGet();
            lastError.set(ex.getClass().getSimpleName() + ": " + ex.getMessage());
            log.warn("Flaky gateway failed for eventId={} policyId={} (inbox rolled back; Spring AMQP will retry up to 3x then route to DLQ): {}",
                    event.eventId(), event.policyId(), ex.getMessage());
            throw ex;
        }

        FulfillmentRecord record = new FulfillmentRecord(
                UUID.randomUUID(),
                event.eventId(),
                event.policyId(),
                event.userId(),
                event.productType(),
                event.amount(),
                "ISSUED",
                event.schemaVersion(),
                event.currency(),
                event.currencyRate(),
                event.settlementCurrency(),
                Instant.now()
        );
        recordRepository.save(record);
        processedCount.incrementAndGet();
        log.info("Fulfilled policyId={} eventId={} schemaVersion=v{} currency={}->{} (rate={})",
                event.policyId(), event.eventId(), event.schemaVersion(),
                event.currency(), event.settlementCurrency(), event.currencyRate());
    }

    public long getProcessedCount() {
        return processedCount.get();
    }

    public long getDuplicateSkippedCount() {
        return duplicateSkippedCount.get();
    }

    public long getFailedAndLostCount() {
        return failedAndLostCount.get();
    }

    public long getDeserializationErrorCount() {
        return deserializationErrorCount.get();
    }

    public String getLastError() {
        return lastError.get();
    }

    public void resetStats() {
        processedCount.set(0);
        duplicateSkippedCount.set(0);
        failedAndLostCount.set(0);
        deserializationErrorCount.set(0);
        lastError.set(null);
    }
}
