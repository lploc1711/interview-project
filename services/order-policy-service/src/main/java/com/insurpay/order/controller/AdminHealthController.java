package com.insurpay.order.controller;

import java.time.Instant;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminHealthController {

    @GetMapping("/health")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> adminHealth() {
        return ResponseEntity.ok(Map.of(
                "service", "order-policy-service",
                "status", "UP",
                "access", "ADMIN_VERIFIED",
                "timestamp", Instant.now().toString()
        ));
    }
}
