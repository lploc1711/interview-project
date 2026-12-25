package com.insurpay.fulfillment.service;

import com.insurpay.fulfillment.config.RabbitMqConsumerConfig;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

/**
 * Phase 3B (FIX 3B): Inspects and replays failed messages from fulfillment.payment.dlq
 * back onto insurpay.events.exchange once downstream systems recover.
 */
@Service
public class DlqReplayService {

    private static final Logger log = LoggerFactory.getLogger(DlqReplayService.class);

    private final RabbitTemplate rabbitTemplate;
    private final AmqpAdmin amqpAdmin;

    public DlqReplayService(RabbitTemplate rabbitTemplate, AmqpAdmin amqpAdmin) {
        this.rabbitTemplate = rabbitTemplate;
        this.amqpAdmin = amqpAdmin;
    }

    public int getDlqMessageCount() {
        QueueInformation info = amqpAdmin.getQueueInfo(RabbitMqConsumerConfig.PAYMENT_DLQ);
        return info != null ? info.getMessageCount() : 0;
    }

    public int replayFromDlq(int maxMessages) {
        int replayed = 0;
        for (int i = 0; i < maxMessages; i++) {
            Message msg = rabbitTemplate.receive(RabbitMqConsumerConfig.PAYMENT_DLQ);
            if (msg == null) {
                break;
            }
            String routingKey = extractOriginalRoutingKey(msg);
            // Remove x-death headers so a future failure gets clean DLX metadata
            msg.getMessageProperties().getHeaders().remove("x-death");
            msg.getMessageProperties().getHeaders().remove("x-first-death-exchange");
            msg.getMessageProperties().getHeaders().remove("x-first-death-queue");
            msg.getMessageProperties().getHeaders().remove("x-first-death-reason");

            rabbitTemplate.send(RabbitMqConsumerConfig.EVENTS_EXCHANGE, routingKey, msg);
            replayed++;
            log.info("Replayed DLQ message #{} messageId={} to exchange={} routingKey={}",
                    replayed, msg.getMessageProperties().getMessageId(),
                    RabbitMqConsumerConfig.EVENTS_EXCHANGE, routingKey);
        }
        return replayed;
    }

    @SuppressWarnings("unchecked")
    private String extractOriginalRoutingKey(Message message) {
        Object xDeathObj = message.getMessageProperties().getHeaders().get("x-death");
        if (xDeathObj instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> entry) {
            Object routingKeys = entry.get("routing-keys");
            if (routingKeys instanceof List<?> keys && !keys.isEmpty() && keys.get(0) instanceof String key) {
                return key;
            }
        }
        return "payment.completed.v1";
    }
}
