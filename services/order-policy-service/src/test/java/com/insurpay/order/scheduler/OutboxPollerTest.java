package com.insurpay.order.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.insurpay.order.config.RabbitMqProducerConfig;
import com.insurpay.order.domain.OutboxEventEntity;
import com.insurpay.order.repository.OutboxEventRepository;
import com.insurpay.order.service.CheckoutService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

class OutboxPollerTest {

    @Test
    void keepsEventAsNewDuringBrokerOutageAndPublishesAfterRecovery() {
        OutboxEventRepository repo = mock(OutboxEventRepository.class);
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        CheckoutService checkoutService = mock(CheckoutService.class);

        OutboxEventEntity event = new OutboxEventEntity(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "POLICY",
                UUID.randomUUID(),
                "PaymentCompletedEvent",
                RabbitMqProducerConfig.ROUTING_KEY_V1,
                1,
                "{\"eventId\":\"test\"}",
                null,
                Instant.now()
        );
        when(repo.findPendingBatchForUpdateSkipLocked(50)).thenReturn(List.of(event));

        OutboxPoller poller = new OutboxPoller(repo, rabbitTemplate, checkoutService);

        // 1) Broker down -> stays NEW with retryCount incremented, never lost
        when(checkoutService.isSimulateBrokerFailure()).thenReturn(true);
        int publishedWhileDown = poller.pollAndPublish();

        assertThat(publishedWhileDown).isZero();
        assertThat(event.getStatus()).isEqualTo(OutboxEventEntity.STATUS_NEW);
        assertThat(event.getRetryCount()).isEqualTo(1);
        assertThat(event.getLastError()).contains("Simulated RabbitMQ broker outage");
        verify(rabbitTemplate, never()).send(any(), any(), any(Message.class));

        // 2) Broker recovers -> publishes to RabbitMQ and marks PUBLISHED
        when(checkoutService.isSimulateBrokerFailure()).thenReturn(false);
        int publishedAfterRecovery = poller.pollAndPublish();

        assertThat(publishedAfterRecovery).isEqualTo(1);
        assertThat(event.getStatus()).isEqualTo(OutboxEventEntity.STATUS_PUBLISHED);
        assertThat(event.getPublishedAt()).isNotNull();
        assertThat(event.getLastError()).isNull();
        verify(rabbitTemplate).send(
                eq(RabbitMqProducerConfig.EVENTS_EXCHANGE),
                eq(RabbitMqProducerConfig.ROUTING_KEY_V1),
                any(Message.class)
        );
    }
}
