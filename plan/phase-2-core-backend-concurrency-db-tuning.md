# Phase 2: Core Backend, Concurrency & Database Tuning

## 1. Overview & Metadata

* **Goal:** Master Spring Boot concurrency controls (`@Version` optimistic locking + safe retries), custom `@Async` thread pool tuning with `CallerRunsPolicy`, PostgreSQL composite B-Tree indexing (`EXPLAIN ANALYZE`), and Redis Cache-Aside with stampede protection.
* **Prerequisites:** Phase 1 complete (`order-policy-service` running against PostgreSQL and Redis).
* **Estimated Effort:** 2 days.
* **Key Interview Topics Covered:** Optimistic vs. pessimistic locking, `ObjectOptimisticLockingFailureException` retry patterns, `ThreadPoolTaskExecutor` sizing & rejection policies, PostgreSQL B-Tree Equality–Sort–Range column ordering, Redis Cache-Aside & cache stampede mitigation.

---

## 2. Architecture & Flow

```mermaid
flowchart LR
    C[20 Concurrent Threads] -->|Claim Promo| S[PromoService @Retryable]
    S -->|UPDATE ... WHERE version=?| PG[(PostgreSQL: orders.promo_quotas)]
    Q[Quote Request] --> PDF["@Async quotePdfExecutor (CallerRunsPolicy)"]
    CAT[GET /api/v1/products] --> R{Redis Cache Hit?}
    R -->|Yes| RES[Return Cached Catalog]
    R -->|No| MTX[SET NX PX Mutex Lock]
    MTX --> DB[(PostgreSQL: orders.products)]
    DB --> R
```

---

## 3. Step-by-Step Implementation Plan

### Step 3.1: Optimistic Locking (`orders.promo_quotas`)
* **Flyway Migration (`V2__promo_quotas_and_products.sql`):**
  * Table `orders.promo_quotas`: `id UUID PK`, `code VARCHAR(50) UNIQUE NOT NULL`, `discount_percent INT NOT NULL`, `remaining_quota INT NOT NULL CHECK (remaining_quota >= 0)`, `version BIGINT NOT NULL DEFAULT 0`.
  * Seed promo `DISCOVER20` with `remaining_quota = 5`.
* **JPA Entity (`domain/PromoQuota.java`):**
  * Annotate `version` field with `@Version private Long version;`.
* **Service & Retry Logic (`service/PromoQuotaService.java`):**
  * Add `spring-retry` and `spring-aspects` (`@EnableRetry` on application class).
  * `claimPromo(String code)`:
    * Annotated with `@Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 5, backoff = @Backoff(delay = 20, maxDelay = 100, random = true))` and `@Transactional`.
    * Loads `PromoQuota`, checks `remainingQuota > 0` (throws `PromoExhaustedException` -> `409 Conflict` if `0`), decrements `remainingQuota`, saves/flushes.
    * `@Recover` method maps exhausted retries to `409 Conflict` (`PromoContentionException`).

### Step 3.2: Dedicated `@Async` Thread Pool (`config/AsyncConfig.java`)
* Enable `@EnableAsync`.
* Define `@Bean("quotePdfExecutor")`:
  * `corePoolSize = 4`
  * `maxPoolSize = 8`
  * `queueCapacity = 20`
  * `threadNamePrefix = "quote-pdf-"`
  * `waitForTasksToCompleteOnShutdown = true`, `awaitTerminationSeconds = 30`
  * `rejectedExecutionHandler = new ThreadPoolExecutor.CallerRunsPolicy()`
* **Async Task (`service/QuotePdfService.java`):**
  * `@Async("quotePdfExecutor")` `CompletableFuture<byte[]> generateQuotePdf(UUID quoteId)` simulating 250ms PDF rendering and logging `Thread.currentThread().getName()`.

### Step 3.3: PostgreSQL 100k+ Row Seeding & Composite B-Tree Tuning
* **Flyway Migration (`V3__policies_table.sql`):**
  * Table `orders.policies`: `id UUID PK`, `user_id VARCHAR(64) NOT NULL`, `product_type VARCHAR(20) NOT NULL`, `status VARCHAR(20) NOT NULL`, `premium_amount NUMERIC(12,2) NOT NULL`, `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`.
* **Seeding Script (`scripts/seed-policies.sql`):**
  * Use PostgreSQL `generate_series(1, 120000)` to insert 120,000 realistic rows across 500 `user_id`s, 4 statuses (`PENDING`, `ISSUED`, `CANCELLED`, `EXPIRED`), and 3 product types over the last 365 days, then run `ANALYZE orders.policies;`.
* **Target Query:**
  ```sql
  EXPLAIN (ANALYZE, BUFFERS)
  SELECT id, product_type, status, premium_amount, created_at
  FROM orders.policies
  WHERE user_id = 'user-042'
    AND status = 'ISSUED'
    AND created_at >= now() - interval '30 days'
  ORDER BY created_at DESC
  LIMIT 20;
  ```
* **Composite B-Tree Index (`V4__policies_composite_index.sql`):**
  * `CREATE INDEX idx_policies_user_status_created ON orders.policies (user_id, status, created_at DESC);`
  * Equality columns first (`user_id`, `status`), followed by range/sort column (`created_at DESC`) to enable an `Index Scan` with zero in-memory `Sort`.

### Step 3.4: Redis Cache-Aside with Stampede Protection (`service/ProductCatalogService.java`)
* **Endpoint:** `GET /api/v1/products` (returns Health, Auto, Travel product definitions) and `PUT /api/v1/admin/products/{id}` (invalidates cache).
* **Dependencies:** `spring-boot-starter-data-redis` (`StringRedisTemplate` + Jackson `ObjectMapper`).
* **Cache-Aside + Mutex Flow:**
  1. Read key `catalog:products:v1` from Redis. If hit, deserialize and return.
  2. On miss, attempt `SET lock:catalog:products:v1 <uuid> NX PX 3000`.
  3. **Lock acquired:** Query PostgreSQL `orders.products`, write JSON to Redis with TTL `60s + ThreadLocalRandom.current().nextInt(15)` (jitter prevents synchronized expiry), then release lock only if value matches `<uuid>` (Lua script).
  4. **Lock not acquired:** Sleep `50ms` and retry reading from Redis (up to 5 attempts) before falling back to DB.

---

## 4. Hands-On Drills & Experiments

### Drill 2A: 20-Thread Optimistic Locking Contention Test
1. Reset `DISCOVER20` `remaining_quota = 5`.
2. Run a JUnit/CLI harness (`ExecutorService` of 20 threads + `CountDownLatch` so all 20 hit `claimPromo("DISCOVER20")` simultaneously).
3. **Verify:**
   * `OptimisticLockingFailureException` is triggered and retried cleanly in logs.
   * Exactly **5** threads succeed, **15** receive `PromoExhaustedException`, and final `remaining_quota` in PostgreSQL is `0` (never negative).

### Drill 2B: Thread Pool Saturation & `CallerRunsPolicy` Backpressure
1. Lower `quotePdfExecutor` temporarily to `core=2, max=2, queue=2` and submit 10 concurrent PDF tasks.
2. **Verify:** First 2 run on `quote-pdf-1/2`, next 2 queue, and tasks 5+ execute on the calling HTTP/test thread (`http-nio-...` or `main`), proving natural backpressure without dropping tasks (`RejectedExecutionException`). Restore `4/8/20`.

### Drill 2C: `EXPLAIN (ANALYZE, BUFFERS)` Before vs. After Indexing
1. Run the target query *before* `V4__policies_composite_index.sql` and save output (expect `Parallel Seq Scan` + `Sort`, higher buffer reads & execution time).
2. Apply `V4__policies_composite_index.sql`, run `ANALYZE orders.policies;`, and re-run `EXPLAIN (ANALYZE, BUFFERS)` (expect `Index Scan using idx_policies_user_status_created`, no `Sort` node, sub-millisecond execution).
3. Document both plans in `docs/sql-tuning-results.md`.

---

## 5. Verification & Definition of Done (DoD)

- [ ] 20-thread promo contention test passes with 5 successes, 15 rejections, `remaining_quota == 0`.
- [ ] `quotePdfExecutor` logs custom thread names and exercises `CallerRunsPolicy` under saturation.
- [ ] `docs/sql-tuning-results.md` contains before/after `EXPLAIN (ANALYZE, BUFFERS)` plans for 120k rows showing `Seq Scan` -> `Index Scan`.
- [ ] `GET /api/v1/products` populates Redis (`TTL` ~60–75s), serves subsequent hits from Redis, and invalidates cleanly on admin update.

---

## 6. R1 Interview Talking Points & Pitfalls

* **Optimistic vs. Pessimistic Locking:** Optimistic (`@Version`) avoids holding DB row locks across application logic and scales well for low-to-medium contention; under extreme hot-row contention (e.g., flash-sale inventory), `SELECT ... FOR UPDATE` or Redis atomic `DECR` avoids excessive retry storms.
* **Why `CallerRunsPolicy`?** `AbortPolicy` drops work; `DiscardPolicy` drops silently; unbounded `LinkedBlockingQueue` (`Integer.MAX_VALUE`) causes `OOM` and never scales `maxPoolSize`. `CallerRunsPolicy` applies backpressure to the caller.
* **Pitfall:** Putting `created_at` *before* `status` in `(user_id, created_at, status)` breaks index-ordered `ORDER BY created_at DESC` when `created_at` is a range predicate (`>=`).
