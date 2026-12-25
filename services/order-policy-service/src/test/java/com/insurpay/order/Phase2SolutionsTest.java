package com.insurpay.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.insurpay.order.config.AsyncConfig;
import com.insurpay.order.domain.Product;
import com.insurpay.order.dto.ProductType;
import com.insurpay.order.repository.ProductRepository;
import com.insurpay.order.service.ProductCatalogService;
import com.insurpay.order.service.QuotePdfService;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Phase 2B (SOLUTIONS): Verifies CallerRunsPolicy backpressure (0 dropped tasks)
 * and Redis Cache-Aside + SET NX PX mutex stampede collapse (15 concurrent requests -> 1 DB hit).
 */
class Phase2SolutionsTest {

    @Test
    void callerRunsPolicyCompletesAllTasksWithZeroDrops() {
        AsyncConfig config = new AsyncConfig();
        ThreadPoolTaskExecutor burstExecutor = (ThreadPoolTaskExecutor) config.quotePdfBurstDemoExecutor();
        try {
            QuotePdfService pdfService = new QuotePdfService(burstExecutor);

            Map<String, Object> report = pdfService.runPdfBurst(10);

            int completed = (int) report.get("completedTasks");
            int dropped = (int) report.get("droppedTasks");
            int callerRuns = (int) report.get("callerRunsBackpressureCount");

            assertThat(completed).isEqualTo(10);
            assertThat(dropped).isZero();
            assertThat(callerRuns).isGreaterThan(0);
        } finally {
            burstExecutor.shutdown();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisCacheAsideWithMutexCollapses15ConcurrentRequestsToSingleDbHit() throws InterruptedException {
        ProductRepository repo = mock(ProductRepository.class);
        when(repo.findAll()).thenReturn(List.of(
                new Product(UUID.randomUUID(), "HEALTH-PLUS", "Health Plus", ProductType.HEALTH, new BigDecimal("0.0180"), "Health")
        ));

        // Thread-safe in-memory Redis stub supporting GET, SET, SET NX PX, and Lua unlock
        ConcurrentHashMap<String, String> store = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0, String.class)));
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
            String key = inv.getArgument(0, String.class);
            String val = inv.getArgument(1, String.class);
            return store.putIfAbsent(key, val) == null;
        });
        doAnswer(inv -> {
            store.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenAnswer(inv -> {
            List<String> keys = inv.getArgument(1, List.class);
            Object ownerObj = inv.getArgument(2);
            String owner = ownerObj != null ? ownerObj.toString() : "";
            return store.remove(keys.get(0), owner) ? 1L : 0L;
        });

        ProductCatalogService catalogService = new ProductCatalogService(repo, redisTemplate, new ObjectMapper());

        int threads = 15;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    assertThat(catalogService.getAllProducts()).hasSize(1);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }

        ready.await();
        start.countDown();
        done.await();
        pool.shutdown();

        // Exactly 1 thread acquired the Redis mutex and queried PostgreSQL; 14 waited and read from Redis!
        assertThat(catalogService.getDbQueryCount()).isEqualTo(1L);
    }
}
