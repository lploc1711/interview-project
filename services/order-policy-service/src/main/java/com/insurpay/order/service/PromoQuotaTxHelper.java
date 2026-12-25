package com.insurpay.order.service;

import com.insurpay.order.domain.PromoQuota;
import com.insurpay.order.exception.PromoExhaustedException;
import com.insurpay.order.repository.PromoQuotaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Separate Spring bean so @Retryable in PromoQuotaService wraps each REQUIRES_NEW transaction
 * cleanly (avoiding Spring AOP self-invocation and Hibernate stale L1 persistence context).
 */
@Component
public class PromoQuotaTxHelper {

    private static final Logger log = LoggerFactory.getLogger(PromoQuotaTxHelper.class);

    private final PromoQuotaRepository promoQuotaRepository;

    public PromoQuotaTxHelper(PromoQuotaRepository promoQuotaRepository) {
        this.promoQuotaRepository = promoQuotaRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PromoQuota claimPromoOnce(String code) {
        PromoQuota quota = promoQuotaRepository.findByCode(code)
                .orElseThrow(() -> new IllegalArgumentException("Unknown promo code: " + code));

        if (quota.getRemainingQuota() <= 0) {
            throw new PromoExhaustedException(code);
        }

        // Keep the same 30ms simulated work window so contention is real and @Version proves itself!
        try {
            Thread.sleep(30);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        quota.setRemainingQuota(quota.getRemainingQuota() - 1);
        // Triggers UPDATE orders.promo_quotas SET remaining_quota = ?, version = version + 1 WHERE id = ? AND version = ?
        PromoQuota saved = promoQuotaRepository.saveAndFlush(quota);
        log.info("Claimed promo={} thread={} remainingQuota={} version={}",
                code, Thread.currentThread().getName(), saved.getRemainingQuota(), saved.getVersion());
        return saved;
    }
}
