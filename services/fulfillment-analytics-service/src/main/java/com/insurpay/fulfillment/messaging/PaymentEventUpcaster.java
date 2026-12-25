package com.insurpay.fulfillment.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.insurpay.fulfillment.dto.NormalizedPaymentEvent;
import com.insurpay.fulfillment.dto.PaymentCompletedEventEnvelope;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

/**
 * Phase 3B (FIX 4): Parses v1, v2, and forward-compatible v3+ payloads into one normalized internal event.
 */
@Component
public class PaymentEventUpcaster {

    private final ObjectMapper tolerantMapper;

    public PaymentEventUpcaster() {
        this.tolerantMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    public NormalizedPaymentEvent parseAndUpcast(String rawJson) {
        PaymentCompletedEventEnvelope envelope;
        try {
            envelope = tolerantMapper.readValue(rawJson, PaymentCompletedEventEnvelope.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Malformed PaymentCompletedEvent JSON", ex);
        }

        int version = envelope.schemaVersion() != null ? envelope.schemaVersion() : 1;
        String baseCurrency = envelope.currency() != null ? envelope.currency() : "USD";
        BigDecimal currencyRate = envelope.currencyRate() != null ? envelope.currencyRate() : BigDecimal.ONE;
        String settlementCurrency = envelope.settlementCurrency() != null ? envelope.settlementCurrency() : baseCurrency;

        return new NormalizedPaymentEvent(
                envelope.eventId(),
                version,
                envelope.policyId(),
                envelope.paymentId(),
                envelope.userId(),
                envelope.productType(),
                envelope.amount(),
                baseCurrency,
                currencyRate,
                settlementCurrency,
                envelope.occurredAt()
        );
    }
}
