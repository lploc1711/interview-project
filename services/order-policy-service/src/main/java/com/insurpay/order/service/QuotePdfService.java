package com.insurpay.order.service;

import com.insurpay.order.config.CorrelationIdFilter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Phase 2B (SOLUTION):
 * 1) generateQuotePdfAsync() runs on dedicated @Async("quotePdfExecutor") with MDC propagation.
 * 2) runPdfBurst() uses CallerRunsPolicy so 0 tasks are dropped under saturation (backpressure).
 */
@Service
public class QuotePdfService {

    private static final Logger log = LoggerFactory.getLogger(QuotePdfService.class);

    private final Executor burstDemoExecutor;

    public QuotePdfService(@Qualifier("quotePdfBurstDemoExecutor") Executor burstDemoExecutor) {
        this.burstDemoExecutor = burstDemoExecutor;
    }

    @Async("quotePdfExecutor")
    public CompletableFuture<Map<String, Object>> generateQuotePdfAsync(UUID quoteId) {
        long start = System.currentTimeMillis();
        String threadName = Thread.currentThread().getName();
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        log.info("Rendering quote PDF asynchronously on thread={} quoteId={} correlationId={}",
                threadName, quoteId, correlationId);
        simulatePdfRender(250);
        long elapsedMs = System.currentTimeMillis() - start;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("quoteId", quoteId);
        result.put("executedOnThread", threadName);
        result.put("propagatedCorrelationId", correlationId);
        result.put("elapsedMs", elapsedMs);
        result.put("diagnosis", "NON-BLOCKING @Async(quotePdfExecutor) with CallerRunsPolicy & MDC propagation!");
        return CompletableFuture.completedFuture(result);
    }

    public Map<String, Object> runPdfBurst(int tasks) {
        String callerThread = Thread.currentThread().getName();
        long start = System.currentTimeMillis();
        List<CompletableFuture<String>> futures = new ArrayList<>();
        List<String> executedThreads = new ArrayList<>();
        List<String> rejectedErrors = new ArrayList<>();
        AtomicInteger callerRunsCount = new AtomicInteger(0);

        for (int i = 1; i <= tasks; i++) {
            final int taskNo = i;
            CompletableFuture<String> future = CompletableFuture.supplyAsync(() -> {
                String currentThread = Thread.currentThread().getName();
                if (currentThread.equals(callerThread)) {
                    callerRunsCount.incrementAndGet();
                    log.info("CallerRunsPolicy backpressure active: task-{} executed on caller thread={}",
                            taskNo, currentThread);
                }
                simulatePdfRender(250);
                return "task-" + taskNo + "@" + currentThread;
            }, burstDemoExecutor);
            futures.add(future);
        }

        for (CompletableFuture<String> future : futures) {
            try {
                executedThreads.add(future.get(10, TimeUnit.SECONDS));
            } catch (Exception ex) {
                log.error("PDF task failed unexpectedly", ex);
                rejectedErrors.add(ex.getMessage());
            }
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("submittedTasks", tasks);
        report.put("poolConfig", "core=2, max=2, queue=2, policy=CallerRunsPolicy");
        report.put("completedTasks", executedThreads.size());
        report.put("droppedTasks", rejectedErrors.size());
        report.put("callerRunsBackpressureCount", callerRunsCount.get());
        report.put("elapsedMs", System.currentTimeMillis() - start);
        report.put("executedOn", executedThreads);
        report.put("rejections", rejectedErrors);
        report.put("diagnosis", "ZERO TASKS DROPPED! CallerRunsPolicy applied backpressure by running overflow tasks on the caller thread.");
        return report;
    }

    private void simulatePdfRender(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
