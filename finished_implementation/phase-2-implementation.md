# Phase 2: Core Backend, Concurrency & Database Tuning — Implementation Notes

* **Status:** `Completed`
* **Date Completed:** `2026-12-24`
* **Build Plan:** [phase-2-core-backend-concurrency-db-tuning.md](../plan/phase-2-core-backend-concurrency-db-tuning.md)
* **R1 Requirements Covered:** Backend Concurrency (`@Version` optimistic locking + `@Retryable`, custom `@Async` `ThreadPoolTaskExecutor` with `CallerRunsPolicy` + MDC `TaskDecorator`), Database & Performance (PostgreSQL composite B-Tree indexing + `EXPLAIN (ANALYZE, BUFFERS)`, Redis Cache-Aside + `SET NX PX` stampede mutex + Lua unlock)

---

## 1. Implemented Files Inventory

| Root File Path | Component / Layer | Responsibility & Key Symbols |
| :--- | :--- | :--- |
| [V2__promo_quotas_and_products.sql](../services/order-policy-service/src/main/resources/db/migration/V2__promo_quotas_and_products.sql) | Flyway / Postgres | Creates `orders.promo_quotas` (`DISCOVER20`, quota `5`) and `orders.products` (`HEALTH`, `AUTO`, `TRAVEL`) |
| [V3__policies_table_unindexed.sql](../services/order-policy-service/src/main/resources/db/migration/V3__policies_table_unindexed.sql) | Flyway / Postgres | Creates `orders.policies` table for 120k-row indexing experiment |
| [V4__phase2_optimistic_lock_and_composite_index.sql](../services/order-policy-service/src/main/resources/db/migration/V4__phase2_optimistic_lock_and_composite_index.sql) | Flyway / Postgres | Adds `version BIGINT` + `CHECK (remaining_quota >= 0)` on `promo_quotas` and composite B-Tree `idx_policies_user_status_created` on `(user_id, status, created_at DESC)` |
| [seed-policies.sql](../scripts/seed-policies.sql) | SQL Script | Seeds `120,000` policies via `generate_series` and runs `ANALYZE` |
| [PromoQuota.java](../services/order-policy-service/src/main/java/com/insurpay/order/domain/PromoQuota.java) | JPA Entity | `@Version private Long version` enforcing `WHERE id = ? AND version = ?` on updates |
| [PromoQuotaTxHelper.java](../services/order-policy-service/src/main/java/com/insurpay/order/service/PromoQuotaTxHelper.java) | Spring Service Helper | `@Transactional(propagation = REQUIRES_NEW)` so each retry opens a fresh DB transaction & Hibernate L1 context |
| [PromoQuotaService.java](../services/order-policy-service/src/main/java/com/insurpay/order/service/PromoQuotaService.java) | Concurrency Service | `@Retryable(retryFor = ObjectOptimisticLockingFailureException.class, maxAttempts = 12, random jitter)` + `@Recover` |
| [AsyncConfig.java](../services/order-policy-service/src/main/java/com/insurpay/order/config/AsyncConfig.java) | Thread Pool Config | `@Bean("quotePdfExecutor")` (`core=4, max=8, queue=20, CallerRunsPolicy`, graceful shutdown, MDC `TaskDecorator`) + `quotePdfBurstDemoExecutor` (`2/2/2`) |
| [QuotePdfService.java](../services/order-policy-service/src/main/java/com/insurpay/order/service/QuotePdfService.java) | Async Service | `@Async("quotePdfExecutor") generateQuotePdfAsync()` + `runPdfBurst()` proving `0` dropped tasks under `CallerRunsPolicy` |
| [ProductCatalogService.java](../services/order-policy-service/src/main/java/com/insurpay/order/service/ProductCatalogService.java) | Redis Caching | Cache-Aside (`catalog:products:v1`), `60–75s` TTL jitter, `SET NX PX` mutex lock (`lock:catalog:products:v1`), Lua-safe unlock, cache eviction |
| [PolicyQueryRepository.java](../services/order-policy-service/src/main/java/com/insurpay/order/repository/PolicyQueryRepository.java) | JDBC / SQL Tuning | Executes `EXPLAIN (ANALYZE, BUFFERS)` on `orders.policies` |
| [Phase2LabController.java](../services/order-policy-service/src/main/java/com/insurpay/order/controller/Phase2LabController.java) | REST Controller | Exposes `/api/v1/products`, `/api/v1/promos/{code}/*`, `/api/v1/quotes/{id}/pdf`, `/api/v1/admin/products/cache/evict`, and `/api/v1/lab/*` |
| [Phase2SolutionsTest.java](../services/order-policy-service/src/test/java/com/insurpay/order/Phase2SolutionsTest.java) | Unit Tests | Verifies `CallerRunsPolicy` (`10/10` completed, `0` dropped) and Redis mutex collapsing `15` concurrent threads into `1` DB query |
| [simulate-promo-race.js](../e2e/src/phase2/simulate-promo-race.js) & [simulate-all-phase2-issues.js](../e2e/src/phase2/simulate-all-phase2-issues.js) | E2E Axios Scripts | Real concurrent HTTP simulations for Before vs. After verification |
| [sql-tuning-results.md](../docs/sql-tuning-results.md) | Docs | Recorded `EXPLAIN (ANALYZE, BUFFERS)` baseline and composite index explanation |

---

## 2. End-to-End Code & Data Flow Walkthrough

1. **Optimistic Locking (`PromoQuotaService` -> `PromoQuotaTxHelper`):**
   * Caller invokes `promoQuotaService.claimPromo("DISCOVER20")`.
   * Spring Retry proxy enters `claimPromo` (outermost, non-transactional) and calls `txHelper.claimPromoOnce()` (`REQUIRES_NEW` transaction).
   * Hibernate issues `UPDATE orders.promo_quotas SET remaining_quota = ?, version = version + 1 WHERE id = ? AND version = ?`.
   * If another thread committed first, `0` rows match -> `ObjectOptimisticLockingFailureException` -> transaction rolls back -> `@Retryable` waits `15–80ms` random jitter and retries on a brand-new Hibernate session until it either claims a real slot or hits `remaining_quota == 0` (`409 PROMO_EXHAUSTED`).
2. **Bounded Async Thread Pool (`AsyncConfig` -> `QuotePdfService`):**
   * `POST /api/v1/quotes/{id}/pdf` returns `CompletableFuture` executed on `quote-pdf-*` threads while `mdcTaskDecorator()` copies `X-Correlation-Id` onto the worker thread and cleans up in `finally`.
   * When saturated (`core + queue` full), `CallerRunsPolicy` executes overflow work on the submitting thread instead of throwing `RejectedExecutionException` (`0` dropped tasks).
3. **Composite B-Tree Index (`V4`):**
   * `(user_id, status, created_at DESC)` satisfies equality predicates first and matches `ORDER BY created_at DESC` directly from leaf order, removing the `Seq Scan` and `Sort`.
4. **Redis Cache-Aside + Stampede Mutex (`ProductCatalogService`):**
   * `GET /api/v1/products` reads `catalog:products:v1` (`X-Cache: HIT`).
   * On cold miss, only 1 caller wins `SET lock:catalog:products:v1 <uuid> NX PX 3000`, queries Postgres, caches JSON with `60 + random(0..14)s` TTL, and unlocks via Lua compare-and-delete. Concurrent callers wait briefly (`40ms` polls) and serve `X-Cache: HIT-AFTER-MUTEX-WAIT` with zero extra DB hits.

---

## 3. Key Design Decisions & R1 Interview Trade-offs

* **Why split `PromoQuotaService` (`@Retryable`) and `PromoQuotaTxHelper` (`@Transactional(REQUIRES_NEW)`)?** Putting both on the same bean/method risks self-invocation proxy bypass or retrying inside an already-corrupted/stale Hibernate persistence context. Separate beans guarantee `@Retryable` wraps a fresh DB transaction every time.
* **Why Lua script for Redis unlock instead of plain `DEL`?** If Thread A pauses (GC/network) past the 3s lock TTL and Thread B acquires the lock, a plain `DEL` by Thread A would delete Thread B's lock. Comparing the unique `lockOwner` UUID atomically in Lua prevents accidental cross-unlock.
* **Why random TTL jitter (`60–75s`)?** Prevents multiple hot keys cached at startup from expiring at the exact same millisecond (avoids synchronized cache avalanches).

---

## 4. Before vs. After Verification Evidence

| Experiment | BEFORE (Phase 2A) | AFTER (Phase 2B) |
| :--- | :--- | :--- |
| **Promo Race (20 threads / 5 quotas)** | `20` succeeded, `15` oversold, DB left at `2` | **`5` succeeded**, `15` `409`, DB `0`, **`0` oversold** (`@Version` + `@Retryable`) |
| **PDF Burst (10 tasks, 2/2/2 pool)** | `4` completed, **`6` dropped** (`AbortPolicy`) | **`10` completed**, **`0` dropped**, caller backpressure active (`Phase2SolutionsTest`) |
| **SQL 120k Rows (`EXPLAIN ANALYZE`)** | `Seq Scan` + `Sort`, `1,264` buffers, `7.27 ms` | **`Index Scan`**, **0 Sort** (`idx_policies_user_status_created`) |
| **Catalog Stampede (15 concurrent)** | **`15` DB queries** (`BYPASS-NO-REDIS`) | **`1` DB query** + `14` Redis waits/hits (`Phase2SolutionsTest`) |

### Commands Run
```powershell
mvn -f services/order-policy-service/pom.xml clean test   # 8/8 passed (BUILD SUCCESS)
npm.cmd --prefix frontend/insurpay-web run build          # 0 errors
```

---

## 5. Self-Check Study Questions

1. Why did `@Transactional` alone fail to stop Lost Updates in `PromoQuotaService` under PostgreSQL `READ COMMITTED`?
2. Why must `@Retryable` execute *outside* `@Transactional(REQUIRES_NEW)`, and what happens if you call `this.claimPromoOnce()` on the same class?
3. Explain Java `ThreadPoolExecutor`'s exact 4-step order (`corePoolSize` → `queue` → `maxPoolSize` → `RejectedExecutionHandler`) and why unbounded queues risk `OutOfMemoryError`.
4. Why does `MDC` disappear inside `@Async` threads, and how does `TaskDecorator` fix it?
5. Why is `(user_id, status, created_at DESC)` better than `(created_at DESC, user_id, status)` for our query?
6. How does `SET NX PX` + Lua compare-and-delete prevent both cache stampede and unsafe lock release?
