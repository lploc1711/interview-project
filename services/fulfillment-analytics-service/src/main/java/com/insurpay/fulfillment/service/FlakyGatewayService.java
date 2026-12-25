package com.insurpay.fulfillment.service;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class FlakyGatewayService {

    private static final Logger log = LoggerFactory.getLogger(FlakyGatewayService.class);

    private final AtomicBoolean enabled = new AtomicBoolean(false);
    private final AtomicReference<Double> failureRate = new AtomicReference<>(0.5);

    public void configure(boolean enabled, double failureRate) {
        this.enabled.set(enabled);
        this.failureRate.set(Math.max(0.0, Math.min(1.0, failureRate)));
        log.warn("FlakyGatewayService configured: enabled={} failureRate={}", enabled, this.failureRate.get());
    }

    public boolean isEnabled() {
        return enabled.get();
    }

    public double getFailureRate() {
        return failureRate.get();
    }

    public void invokePolicyIssuerGateway(String policyId) {
        if (enabled.get() && ThreadLocalRandom.current().nextDouble() < failureRate.get()) {
            throw new IllegalStateException("Flaky downstream policy-issuer gateway failed for policyId=" + policyId);
        }
    }
}
