package com.insurpay.order.service;

import com.insurpay.order.domain.PromoQuota;
import com.insurpay.order.exception.PromoExhaustedException;
import com.insurpay.order.repository.PromoQuotaRepository;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Recover;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase 2B (SOLUTION): Optimistic locking (@Version) + bounded random-jitter @Retryable.
 * Each retry executes inside a fresh REQUIRES_NEW transaction in PromoQuotaTxHelper.
 */
@Service
public class PromoQuotaService {

    private static final Logger log = LoggerFactory.getLogger(PromoQuotaService.class);

    private final PromoQuotaTxHelper txHelper;
    private final PromoQuotaRepository promoQuotaRepository;
    private final AtomicLong optimisticLockRetries = new AtomicLong(0);

    public PromoQuotaService(PromoQuotaTxHelper txHelper, PromoQuotaRepository promoQuotaRepository) {
        this.txHelper = txHelper;
        this.promoQuotaRepository = promoQuotaRepository;
    }

    @Retryable(
            retryFor = ObjectOptimisticLockingFailureException.class,
            maxAttempts = 12,
            backoff = @Backoff(delay = 15, maxDelay = 80, random = true)
    )
    public PromoQuota claimPromo(String code) {
        try {
            return txHelper.claimPromoOnce(code);
        } catch (ObjectOptimisticLockingFailureException ex) {
            long count = optimisticLockRetries.incrementAndGet();
            log.warn("Optimistic lock conflict #{} on promo={} thread={} -> retrying with fresh DB row",
                    count, code, Thread.currentThread().getName());
            throw ex;
        }
    }

    @Recover
    public PromoQuota recoverOptimisticLock(ObjectOptimisticLockingFailureException ex, String code) {
        log.error("Exhausted optimistic lock retries on promo={} thread={}", code, Thread.currentThread().getName());
        throw new PromoExhaustedException(code);
    }

    /**
     * Spring Retry routes ALL exceptions to @Recover once any @Recover method exists on the bean.
     * Re-throwing PromoExhaustedException here ensures GlobalExceptionHandler returns HTTP 409 (not 500).
     */
    @Recover
    public PromoQuota recoverExhausted(PromoExhaustedException ex, String code) {
        throw ex;
    }

    @Transactional
    public void resetQuota(String code, int remainingQuota) {
        optimisticLockRetries.set(0);
        PromoQuota quota = promoQuotaRepository.findByCode(code)
                .orElseThrow(() -> new IllegalArgumentException("Unknown promo code: " + code));
        quota.setRemainingQuota(remainingQuota);
        promoQuotaRepository.saveAndFlush(quota);
    }

    @Transactional(readOnly = true)
    public int getRemainingQuota(String code) {
        return promoQuotaRepository.findByCode(code)
                .map(PromoQuota::getRemainingQuota)
                .orElseThrow(() -> new IllegalArgumentException("Unknown promo code: " + code));
    }

    public long getOptimisticLockRetryCount() {
        return optimisticLockRetries.get();
    }
}
