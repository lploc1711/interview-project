package com.insurpay.fulfillment.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Phase 3B (FIX 3B): RabbitMQ Topic Exchange + Dead Letter Exchange (DLX) + Dead Letter Queue (DLQ).
 * After 3 failed retry attempts, Spring rejects (requeue=false) and RabbitMQ routes to fulfillment.payment.dlq.
 */
@Configuration
public class RabbitMqConsumerConfig {

    public static final String EVENTS_EXCHANGE = "insurpay.events.exchange";
    public static final String EVENTS_DLX = "insurpay.events.dlx";
    public static final String PAYMENT_QUEUE = "fulfillment.payment.queue";
    public static final String PAYMENT_DLQ = "fulfillment.payment.dlq";
    public static final String ROUTING_KEY_PATTERN = "payment.completed.*";

    @Bean
    public TopicExchange insurpayEventsExchange() {
        return new TopicExchange(EVENTS_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange insurpayEventsDlx() {
        return new DirectExchange(EVENTS_DLX, true, false);
    }

    @Bean
    public Queue fulfillmentPaymentQueue() {
        return QueueBuilder.durable(PAYMENT_QUEUE)
                .withArgument("x-dead-letter-exchange", EVENTS_DLX)
                .withArgument("x-dead-letter-routing-key", PAYMENT_DLQ)
                .build();
    }

    @Bean
    public Queue fulfillmentPaymentDlq() {
        return QueueBuilder.durable(PAYMENT_DLQ).build();
    }

    @Bean
    public Binding paymentBinding(Queue fulfillmentPaymentQueue, TopicExchange insurpayEventsExchange) {
        return BindingBuilder.bind(fulfillmentPaymentQueue)
                .to(insurpayEventsExchange)
                .with(ROUTING_KEY_PATTERN);
    }

    @Bean
    public Binding paymentDlqBinding(Queue fulfillmentPaymentDlq, DirectExchange insurpayEventsDlx) {
        return BindingBuilder.bind(fulfillmentPaymentDlq)
                .to(insurpayEventsDlx)
                .with(PAYMENT_DLQ);
    }
}
