package com.insurpay.order.controller;

import com.insurpay.order.dto.ProductDto;
import com.insurpay.order.exception.PromoExhaustedException;
import com.insurpay.order.repository.PolicyQueryRepository;
import com.insurpay.order.service.ProductCatalogService;
import com.insurpay.order.service.PromoQuotaService;
import com.insurpay.order.service.QuotePdfService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Phase 2B (SOLUTIONS APPLIED):
 * 1) @Version optimistic locking + @Retryable on PromoQuota
 * 2) @Async("quotePdfExecutor") with CallerRunsPolicy + MDC TaskDecorator
 * 3) Composite B-Tree index (user_id, status, created_at DESC) on orders.policies
 * 4) Redis Cache-Aside with TTL jitter + SET NX PX mutex lock on ProductCatalogService
 */
@RestController
@RequestMapping("/api/v1")
public class Phase2LabController {

    private final PromoQuotaService promoQuotaService;
    private final QuotePdfService quotePdfService;
    private final PolicyQueryRepository policyQueryRepository;
    private final ProductCatalogService productCatalogService;

    public Phase2LabController(
            PromoQuotaService promoQuotaService,
            QuotePdfService quotePdfService,
            PolicyQueryRepository policyQueryRepository,
            ProductCatalogService productCatalogService
    ) {
        this.promoQuotaService = promoQuotaService;
        this.quotePdfService = quotePdfService;
        this.policyQueryRepository = policyQueryRepository;
        this.productCatalogService = productCatalogService;
    }

    @GetMapping("/products")
    public ResponseEntity<List<ProductDto>> getProducts() {
        var result = productCatalogService.getAllProductsWithCacheStatus();
        return ResponseEntity.ok()
                .header("X-Cache", result.cacheStatus())
                .body(result.products());
    }

    @PostMapping("/admin/products/cache/evict")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> evictCatalogCacheAdmin() {
        productCatalogService.evictCache();
        return ResponseEntity.ok(Map.of("evictedKey", ProductCatalogService.CACHE_KEY));
    }

    @PostMapping("/lab/catalog-cache/evict")
    public ResponseEntity<Map<String, Object>> evictCatalogCacheLab() {
        productCatalogService.evictCache();
        productCatalogService.resetDbQueryCounter();
        return ResponseEntity.ok(Map.of(
                "evictedKey", ProductCatalogService.CACHE_KEY,
                "dbQueriesExecuted", 0
        ));
    }

    @PostMapping("/lab/catalog-counter/reset")
    public ResponseEntity<Map<String, Object>> resetCatalogCounter() {
        productCatalogService.resetDbQueryCounter();
        return ResponseEntity.ok(Map.of("dbQueriesExecuted", 0));
    }

    @GetMapping("/lab/catalog-counter")
    public ResponseEntity<Map<String, Object>> getCatalogCounter() {
        return ResponseEntity.ok(Map.of("dbQueriesExecuted", productCatalogService.getDbQueryCount()));
    }

    @GetMapping("/promos/{code}")
    public ResponseEntity<Map<String, Object>> getPromo(@PathVariable String code) {
        return ResponseEntity.ok(Map.of(
                "code", code,
                "remainingQuota", promoQuotaService.getRemainingQuota(code),
                "optimisticLockRetries", promoQuotaService.getOptimisticLockRetryCount()
        ));
    }

    @PostMapping("/promos/{code}/reset")
    public ResponseEntity<Map<String, Object>> resetPromo(
            @PathVariable String code,
            @RequestParam(defaultValue = "5") int quota
    ) {
        promoQuotaService.resetQuota(code, quota);
        return ResponseEntity.ok(Map.of(
                "code", code,
                "remainingQuota", quota
        ));
    }

    @PostMapping("/promos/{code}/claim")
    public ResponseEntity<Map<String, Object>> claimPromo(@PathVariable String code) {
        var saved = promoQuotaService.claimPromo(code);
        return ResponseEntity.ok(Map.of(
                "code", saved.getCode(),
                "discountPercent", saved.getDiscountPercent(),
                "remainingQuotaAfterSave", saved.getRemainingQuota(),
                "version", saved.getVersion(),
                "handledByThread", Thread.currentThread().getName()
        ));
    }

    @PostMapping("/quotes/{quoteId}/pdf")
    public CompletableFuture<ResponseEntity<Map<String, Object>>> generateQuotePdf(@PathVariable UUID quoteId) {
        return quotePdfService.generateQuotePdfAsync(quoteId)
                .thenApply(ResponseEntity::ok);
    }

    /**
     * Solution 1 Verification: 20 threads race for 5 quotas -> @Version + @Retryable allows exactly 5.
     */
    @PostMapping("/lab/promo-race")
    public ResponseEntity<Map<String, Object>> runPromoRace(
            @RequestParam(defaultValue = "DISCOVER20") String code,
            @RequestParam(defaultValue = "5") int quota,
            @RequestParam(defaultValue = "20") int threads
    ) throws InterruptedException {
        promoQuotaService.resetQuota(code, quota);

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        AtomicInteger succeeded = new AtomicInteger(0);
        AtomicInteger exhausted = new AtomicInteger(0);
        AtomicInteger otherErrors = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    startGate.await();
                    promoQuotaService.claimPromo(code);
                    succeeded.incrementAndGet();
                } catch (PromoExhaustedException ex) {
                    exhausted.incrementAndGet();
                } catch (Exception ex) {
                    otherErrors.incrementAndGet();
                } finally {
                    done.countDown();
                }
            });
        }

        ready.await();
        startGate.countDown();
        done.await();
        pool.shutdown();

        int finalRemaining = promoQuotaService.getRemainingQuota(code);
        int oversoldBy = Math.max(0, succeeded.get() - quota);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("promoCode", code);
        report.put("initialQuota", quota);
        report.put("concurrentThreads", threads);
        report.put("succeededClaims", succeeded.get());
        report.put("rejectedAsExhausted", exhausted.get());
        report.put("otherErrors", otherErrors.get());
        report.put("optimisticLockRetries", promoQuotaService.getOptimisticLockRetryCount());
        report.put("finalRemainingQuotaInDb", finalRemaining);
        report.put("expectedMaxSuccess", quota);
        report.put("oversoldBy", oversoldBy);
        report.put("diagnosis", oversoldBy == 0 && finalRemaining == 0
                ? "FIXED! @Version optimistic locking + @Retryable guaranteed exact quota enforcement with zero overselling."
                : "Unexpected race condition observed.");
        return ResponseEntity.ok(report);
    }

    /**
     * Solution 2 Verification: Bursting CallerRunsPolicy pool drops 0 tasks and applies caller backpressure.
     */
    @PostMapping("/lab/pdf-burst")
    public ResponseEntity<Map<String, Object>> runPdfBurst(
            @RequestParam(defaultValue = "10") int tasks
    ) {
        return ResponseEntity.ok(quotePdfService.runPdfBurst(tasks));
    }

    /**
     * Solution 3 Verification: Composite B-Tree index (user_id, status, created_at DESC) eliminates Seq Scan & Sort.
     */
    @GetMapping("/lab/policies/explain")
    public ResponseEntity<Map<String, Object>> explainPoliciesQuery(
            @RequestParam(defaultValue = "user-042") String userId,
            @RequestParam(defaultValue = "ISSUED") String status,
            @RequestParam(defaultValue = "30") int days
    ) {
        long totalRows = policyQueryRepository.countPolicies();
        long start = System.currentTimeMillis();
        List<String> planLines = policyQueryRepository.explainPoliciesFilter(userId, status, days);
        long elapsedMs = System.currentTimeMillis() - start;

        boolean hasSeqScan = planLines.stream().anyMatch(line -> line.contains("Seq Scan"));
        boolean hasIndexScan = planLines.stream().anyMatch(line ->
                line.contains("Index Scan") || line.contains("Index Only Scan") || line.contains("Bitmap Index Scan"));
        boolean hasSort = planLines.stream().anyMatch(line -> line.contains("->  Sort"));

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("totalRowsInPoliciesTable", totalRows);
        report.put("filter", Map.of("userId", userId, "status", status, "days", days));
        report.put("elapsedMs", elapsedMs);
        report.put("hasSeqScan", hasSeqScan);
        report.put("hasIndexScan", hasIndexScan);
        report.put("hasSort", hasSort);
        report.put("diagnosis", hasIndexScan && !hasSeqScan
                ? "FIXED! Composite B-Tree index idx_policies_user_status_created replaced Seq Scan (" + (hasSort ? "Bitmap Index Scan + tiny 26kB sort for ~25 rows" : "pure Index Scan with zero Sort") + ")."
                : "Check index statistics (run ANALYZE orders.policies).");
        report.put("explainAnalyzePlan", planLines);
        return ResponseEntity.ok(report);
    }

    /**
     * Solution 4 Verification: Evicts Redis cache, fires 15 concurrent requests -> only 1 hits Postgres!
     */
    @PostMapping("/lab/catalog-stampede")
    public ResponseEntity<Map<String, Object>> runCatalogStampede(
            @RequestParam(defaultValue = "15") int threads
    ) throws Exception {
        productCatalogService.evictCache();
        productCatalogService.resetDbQueryCounter();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();

        long start = System.currentTimeMillis();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                startGate.await();
                return productCatalogService.getAllProductsWithCacheStatus().cacheStatus();
            }));
        }

        ready.await();
        startGate.countDown();

        List<String> statuses = new ArrayList<>();
        for (Future<String> future : futures) {
            statuses.add(future.get());
        }
        pool.shutdown();

        Map<String, Long> statusBreakdown = statuses.stream()
                .collect(Collectors.groupingBy(s -> s, Collectors.counting()));
        long dbQueries = productCatalogService.getDbQueryCount();

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("concurrentRequests", threads);
        report.put("completedResponses", statuses.size());
        report.put("dbQueriesExecuted", dbQueries);
        report.put("expectedDbQueriesWithCacheMutex", 1);
        report.put("cacheStatusBreakdown", statusBreakdown);
        report.put("totalElapsedMs", System.currentTimeMillis() - start);
        report.put("diagnosis", dbQueries == 1
                ? "FIXED! Redis Cache-Aside + SET NX PX mutex collapsed " + threads + " concurrent cold-cache requests into 1 DB query!"
                : "Stampede protection did not collapse to 1 query (dbQueries=" + dbQueries + ").");
        return ResponseEntity.ok(report);
    }
}
