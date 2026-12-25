package com.insurpay.fulfillment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.insurpay.fulfillment.domain.FulfillmentRecord;
import com.insurpay.fulfillment.dto.NormalizedPaymentEvent;
import com.insurpay.fulfillment.messaging.PaymentEventListener;
import com.insurpay.fulfillment.messaging.PaymentEventUpcaster;
import com.insurpay.fulfillment.repository.FulfillmentRecordRepository;
import com.insurpay.fulfillment.repository.InboxEventRepository;
import com.insurpay.fulfillment.service.FlakyGatewayService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

class Phase3SolutionsTest {

    private final PaymentEventUpcaster upcaster = new PaymentEventUpcaster();

    @Test
    void upcastsV1PayloadWithDefaultCurrencyRateAndSettlementCurrency() {
        String v1Json = """
                {
                  "eventId": "33333333-3333-3333-3333-333333333331",
                  "schemaVersion": 1,
                  "policyId": "44444444-4444-4444-4444-444444444441",
                  "paymentId": "55555555-5555-5555-5555-555555555551",
                  "userId": "user-123",
                  "productType": "AUTO",
                  "amount": 650.00,
                  "currency": "USD",
                  "occurredAt": "2026-12-25T03:00:00Z"
                }
                """;

        NormalizedPaymentEvent event = upcaster.parseAndUpcast(v1Json);

        assertThat(event.schemaVersion()).isEqualTo(1);
        assertThat(event.currencyRate()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(event.settlementCurrency()).isEqualTo("USD");
    }

    @Test
    void parsesV2PayloadAndIgnoresUnknownFutureV3Fields() {
        InboxEventRepository inboxRepo = mock(InboxEventRepository.class);
        FulfillmentRecordRepository recordRepo = mock(FulfillmentRecordRepository.class);
        when(inboxRepo.tryRecordEvent(any(), anyString())).thenReturn(true);

        PaymentEventListener listener = new PaymentEventListener(upcaster, inboxRepo, recordRepo, new FlakyGatewayService());

        String v2WithFutureField = """
                {
                  "eventId": "33333333-3333-3333-3333-333333333333",
                  "schemaVersion": 2,
                  "policyId": "44444444-4444-4444-4444-444444444444",
                  "paymentId": "55555555-5555-5555-5555-555555555555",
                  "userId": "user-123",
                  "productType": "TRAVEL",
                  "amount": 195.00,
                  "currency": "USD",
                  "currencyRate": 0.92,
                  "settlementCurrency": "EUR",
                  "futureV3Field": "ignored-safely",
                  "occurredAt": "2026-12-25T03:00:00Z"
                }
                """;
        Message message = new Message(v2WithFutureField.getBytes(StandardCharsets.UTF_8), new MessageProperties());

        listener.onPaymentCompleted(message);

        ArgumentCaptor<FulfillmentRecord> captor = ArgumentCaptor.forClass(FulfillmentRecord.class);
        verify(recordRepo, times(1)).save(captor.capture());
        FulfillmentRecord saved = captor.getValue();
        assertThat(saved.getSchemaVersion()).isEqualTo(2);
        assertThat(saved.getCurrencyRate()).isEqualByComparingTo(new BigDecimal("0.92"));
        assertThat(saved.getSettlementCurrency()).isEqualTo("EUR");
        assertThat(listener.getDeserializationErrorCount()).isZero();
    }

    @Test
    void duplicateEventIdIsSkippedByIdempotentInbox() {
        InboxEventRepository inboxRepo = mock(InboxEventRepository.class);
        FulfillmentRecordRepository recordRepo = mock(FulfillmentRecordRepository.class);
        when(inboxRepo.tryRecordEvent(any(), anyString())).thenReturn(true, false);

        PaymentEventListener listener = new PaymentEventListener(upcaster, inboxRepo, recordRepo, new FlakyGatewayService());

        String v1Json = """
                {
                  "eventId": "33333333-3333-3333-3333-333333333331",
                  "schemaVersion": 1,
                  "policyId": "44444444-4444-4444-4444-444444444441",
                  "paymentId": "55555555-5555-5555-5555-555555555551",
                  "userId": "user-123",
                  "productType": "AUTO",
                  "amount": 650.00,
                  "currency": "USD",
                  "occurredAt": "2026-12-25T03:00:00Z"
                }
                """;
        Message message = new Message(v1Json.getBytes(StandardCharsets.UTF_8), new MessageProperties());

        listener.onPaymentCompleted(message);
        listener.onPaymentCompleted(message);

        verify(recordRepo, times(1)).save(any());
        assertThat(listener.getProcessedCount()).isEqualTo(1L);
        assertThat(listener.getDuplicateSkippedCount()).isEqualTo(1L);
    }
}
