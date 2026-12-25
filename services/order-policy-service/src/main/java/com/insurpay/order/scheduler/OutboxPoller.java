package com.insurpay.order.scheduler;

import com.insurpay.order.config.RabbitMqProducerConfig;
import com.insurpay.order.domain.OutboxEventEntity;
import com.insurpay.order.repository.OutboxEventRepository;
import com.insurpay.order.service.CheckoutService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 3B (FIX 2): Background Transactional Outbox poller using SELECT ... FOR UPDATE SKIP LOCKED.
 * Safe across multiple horizontally scaled replicas and resilient to temporary RabbitMQ outages.
 */
@Component
public class OutboxPoller {

    private static final Logger log = LoggerFactory.getLogger(OutboxPoller.class);
    private static final int BATCH_SIZE = 50;

    private final OutboxEventRepository outboxEventRepository;
    private final RabbitTemplate rabbitTemplate;
    private final CheckoutService checkoutService;

    public OutboxPoller(
            OutboxEventRepository outboxEventRepository,
            RabbitTemplate rabbitTemplate,
            CheckoutService checkoutService
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.checkoutService = checkoutService;
    }

    @Scheduled(fixedDelay = 500)
    @Transactional
    public int pollAndPublish() {
        List<OutboxEventEntity> batch = outboxEventRepository.findPendingBatchForUpdateSkipLocked(BATCH_SIZE);
        if (batch.isEmpty()) {
            return 0;
        }

        int published = 0;
        for (OutboxEventEntity event : batch) {
            try {
                if (checkoutService.isSimulateBrokerFailure()) {
                    throw new IllegalStateException("Simulated RabbitMQ broker outage during outbox publish");
                }

                Message message = MessageBuilder
                        .withBody(event.getPayload().getBytes(StandardCharsets.UTF_8))
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setMessageId(event.getEventId().toString())
                        .setHeader("schemaVersion", event.getSchemaVersion())
                        .build();

                rabbitTemplate.send(RabbitMqProducerConfig.EVENTS_EXCHANGE, event.getRoutingKey(), message);

                event.setStatus(OutboxEventEntity.STATUS_PUBLISHED);
                event.setPublishedAt(Instant.now());
                event.setLastError(null);
                outboxEventRepository.save(event);
                published++;

                log.info("Outbox PUBLISHED eventId={} policyId={} routingKey={} retries={}",
                        event.getEventId(), event.getAggregateId(), event.getRoutingKey(), event.getRetryCount());
            } catch (Exception ex) {
                event.setRetryCount(event.getRetryCount() + 1);
                event.setLastError(ex.getMessage());
                // Keep status = 'NEW' so the next poll cycle retries automatically once RabbitMQ recovers!
                outboxEventRepository.save(event);
                log.warn("Outbox publish failed (kept as NEW for retry #{}) eventId={} policyId={}: {}",
                        event.getRetryCount(), event.getEventId(), event.getAggregateId(), ex.getMessage());
            }
        }
        return published;
    }
}
