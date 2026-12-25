package com.insurpay.order.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.insurpay.order.dto.ProductDto;
import com.insurpay.order.repository.ProductRepository;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/**
 * Phase 2B (SOLUTION): Redis Cache-Aside with short TTL + random jitter,
 * SET NX PX distributed mutex lock against cache stampede, and atomic Lua unlock.
 */
@Service
public class ProductCatalogService {

    private static final Logger log = LoggerFactory.getLogger(ProductCatalogService.class);

    public static final String CACHE_KEY = "catalog:products:v1";
    public static final String LOCK_KEY = "lock:catalog:products:v1";
    private static final Duration LOCK_TTL = Duration.ofSeconds(3);
    private static final long BASE_CACHE_TTL_SECONDS = 60L;
    private static final int TTL_JITTER_SECONDS = 15;
    private static final int MAX_WAIT_ATTEMPTS = 15;
    private static final long WAIT_POLL_MS = 40L;

    private static final DefaultRedisScript<Long> UNLOCK_LUA_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private static final TypeReference<List<ProductDto>> PRODUCT_LIST_TYPE = new TypeReference<>() {};

    private final ProductRepository productRepository;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AtomicLong dbQueryCounter = new AtomicLong(0);

    public record CatalogResult(List<ProductDto> products, String cacheStatus) {}

    public ProductCatalogService(
            ProductRepository productRepository,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper
    ) {
        this.productRepository = productRepository;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public CatalogResult getAllProductsWithCacheStatus() {
        // 1. Fast path: Redis Cache-Aside read
        List<ProductDto> cached = readFromCache();
        if (cached != null) {
            return new CatalogResult(cached, "HIT");
        }

        // 2. Cache miss: try acquiring distributed mutex (SET lock_key <owner> NX PX 3000)
        String lockOwner = UUID.randomUUID().toString();
        Boolean lockAcquired = redisTemplate.opsForValue().setIfAbsent(LOCK_KEY, lockOwner, LOCK_TTL);

        if (Boolean.TRUE.equals(lockAcquired)) {
            try {
                // Double-check after acquiring lock in case cache was just populated
                List<ProductDto> doubleChecked = readFromCache();
                if (doubleChecked != null) {
                    return new CatalogResult(doubleChecked, "HIT-DOUBLE-CHECK");
                }

                List<ProductDto> loaded = loadFromDatabase();
                writeToCache(loaded);
                return new CatalogResult(loaded, "MISS-DB-LOADED");
            } finally {
                releaseLockSafely(lockOwner);
            }
        }

        // 3. Another request holds the mutex -> poll Redis briefly instead of hammering PostgreSQL
        for (int attempt = 1; attempt <= MAX_WAIT_ATTEMPTS; attempt++) {
            sleepQuietly(WAIT_POLL_MS);
            List<ProductDto> populated = readFromCache();
            if (populated != null) {
                log.info("Cache populated by mutex holder after {}ms wait -> serving from Redis", attempt * WAIT_POLL_MS);
                return new CatalogResult(populated, "HIT-AFTER-MUTEX-WAIT");
            }
        }

        // 4. Graceful fallback if lock holder died before populating
        log.warn("Mutex wait timed out; falling back to PostgreSQL");
        List<ProductDto> fallback = loadFromDatabase();
        writeToCache(fallback);
        return new CatalogResult(fallback, "MISS-FALLBACK-DB");
    }

    public List<ProductDto> getAllProducts() {
        return getAllProductsWithCacheStatus().products();
    }

    public void evictCache() {
        redisTemplate.delete(CACHE_KEY);
        redisTemplate.delete(LOCK_KEY);
        log.info("Evicted Redis cache key={}", CACHE_KEY);
    }

    public void resetDbQueryCounter() {
        dbQueryCounter.set(0);
    }

    public long getDbQueryCount() {
        return dbQueryCounter.get();
    }

    private List<ProductDto> loadFromDatabase() {
        long hitNumber = dbQueryCounter.incrementAndGet();
        // Keep the same 150ms simulated catalog latency so stampede protection is unmistakably proven
        sleepQuietly(150);
        List<ProductDto> products = productRepository.findAll().stream()
                .map(ProductDto::from)
                .toList();
        log.info("DB query #{} executed for product catalog (cache miss rebuild)", hitNumber);
        return products;
    }

    private List<ProductDto> readFromCache() {
        try {
            String json = redisTemplate.opsForValue().get(CACHE_KEY);
            if (json == null || json.isBlank()) {
                return null;
            }
            return objectMapper.readValue(json, PRODUCT_LIST_TYPE);
        } catch (Exception ex) {
            log.warn("Redis read/deserialize failed for key={}; treating as cache miss", CACHE_KEY, ex);
            return null;
        }
    }

    private void writeToCache(List<ProductDto> products) {
        try {
            String json = objectMapper.writeValueAsString(products);
            long ttlSeconds = BASE_CACHE_TTL_SECONDS + ThreadLocalRandom.current().nextInt(TTL_JITTER_SECONDS);
            redisTemplate.opsForValue().set(CACHE_KEY, json, Duration.ofSeconds(ttlSeconds));
            log.info("Cached {} products in Redis key={} ttl={}s", products.size(), CACHE_KEY, ttlSeconds);
        } catch (Exception ex) {
            log.warn("Failed to write product catalog to Redis", ex);
        }
    }

    private void releaseLockSafely(String lockOwner) {
        try {
            redisTemplate.execute(UNLOCK_LUA_SCRIPT, Collections.singletonList(LOCK_KEY), lockOwner);
        } catch (Exception ex) {
            log.warn("Failed to release Redis mutex lock={}", LOCK_KEY, ex);
        }
    }

    private void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
