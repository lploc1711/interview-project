package com.insurpay.fulfillment.controller;

import com.insurpay.fulfillment.config.RabbitMqConsumerConfig;
import com.insurpay.fulfillment.service.DlqReplayService;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/dlq")
public class AdminDlqController {

    private final DlqReplayService dlqReplayService;

    public AdminDlqController(DlqReplayService dlqReplayService) {
        this.dlqReplayService = dlqReplayService;
    }

    @GetMapping("/stats")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> getDlqStats() {
        return ResponseEntity.ok(Map.of(
                "dlqName", RabbitMqConsumerConfig.PAYMENT_DLQ,
                "messageCount", dlqReplayService.getDlqMessageCount()
        ));
    }

    @PostMapping("/replay")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> replayDlq(
            @RequestParam(defaultValue = "20") int maxMessages
    ) {
        int replayed = dlqReplayService.replayFromDlq(maxMessages);
        return ResponseEntity.ok(Map.of(
                "dlqName", RabbitMqConsumerConfig.PAYMENT_DLQ,
                "replayedCount", replayed,
                "remainingInDlq", dlqReplayService.getDlqMessageCount()
        ));
    }
}
