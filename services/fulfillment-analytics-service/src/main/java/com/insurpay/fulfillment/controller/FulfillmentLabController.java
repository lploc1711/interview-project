package com.insurpay.fulfillment.controller;

import com.insurpay.fulfillment.domain.FulfillmentRecord;
import com.insurpay.fulfillment.messaging.PaymentEventListener;
import com.insurpay.fulfillment.repository.FulfillmentRecordRepository;
import com.insurpay.fulfillment.repository.InboxEventRepository;
import com.insurpay.fulfillment.service.FlakyGatewayService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class FulfillmentLabController {

    private final InboxEventRepository inboxEventRepository;
    private final FulfillmentRecordRepository recordRepository;
    private final FlakyGatewayService flakyGatewayService;
    private final PaymentEventListener paymentEventListener;

    public FulfillmentLabController(
            InboxEventRepository inboxEventRepository,
            FulfillmentRecordRepository recordRepository,
            FlakyGatewayService flakyGatewayService,
            PaymentEventListener paymentEventListener
    ) {
        this.inboxEventRepository = inboxEventRepository;
        this.recordRepository = recordRepository;
        this.flakyGatewayService = flakyGatewayService;
        this.paymentEventListener = paymentEventListener;
    }

    @PostMapping("/internal/chaos/flaky-gateway")
    public ResponseEntity<Map<String, Object>> configureFlakyGateway(
            @RequestParam boolean enabled,
            @RequestParam(defaultValue = "0.5") double failureRate
    ) {
        flakyGatewayService.configure(enabled, failureRate);
        return ResponseEntity.ok(Map.of(
                "enabled", flakyGatewayService.isEnabled(),
                "failureRate", flakyGatewayService.getFailureRate()
        ));
    }

    @GetMapping("/fulfillment/records")
    public ResponseEntity<Map<String, Object>> getRecords(
            @RequestParam(required = false) UUID eventId,
            @RequestParam(required = false) UUID policyId
    ) {
        List<FulfillmentRecord> records;
        if (eventId != null) {
            records = recordRepository.findByEventIdOrderByCreatedAtAsc(eventId);
        } else if (policyId != null) {
            records = recordRepository.findByPolicyIdOrderByCreatedAtAsc(policyId);
        } else {
            records = recordRepository.findAll();
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("recordCount", records.size());
        if (eventId != null) {
            result.put("inboxRecorded", inboxEventRepository.exists(eventId));
        }
        result.put("records", records);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/fulfillment/stats")
    public ResponseEntity<Map<String, Object>> getStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("processedCount", paymentEventListener.getProcessedCount());
        stats.put("duplicateSkippedCount", paymentEventListener.getDuplicateSkippedCount());
        stats.put("failedAndLostCount", paymentEventListener.getFailedAndLostCount());
        stats.put("deserializationErrorCount", paymentEventListener.getDeserializationErrorCount());
        stats.put("lastError", paymentEventListener.getLastError());
        return ResponseEntity.ok(stats);
    }

    @PostMapping("/fulfillment/stats/reset")
    public ResponseEntity<Map<String, Object>> resetStats() {
        paymentEventListener.resetStats();
        return ResponseEntity.ok(Map.of("reset", true));
    }
}
