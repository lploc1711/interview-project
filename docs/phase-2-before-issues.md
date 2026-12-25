# Phase 2A — Reproducing Backend & Database Issues (Before Solutions)

This baseline implements all 4 Phase 2 features **without** their production fixes so you can trigger and inspect each failure directly.

## How to Run the Live Experiments

1. Start Docker infra (if not running):
   ```powershell
   docker-compose -f infra/docker-compose.yml up -d
   ```
2. Start (or restart) `order-policy-service` so Flyway applies `V2__promo_quotas_and_products.sql` and `V3__policies_table_unindexed.sql`:
   ```powershell
   mvn -f services/order-policy-service/pom.xml spring-boot:run
   ```
3. Seed 120,000 dummy rows into `orders.policies`:
   ```powershell
   Get-Content scripts/seed-policies.sql | docker exec -i insurpay-postgres psql -U insurpay -d insurpay
   ```
4. Start Angular SPA (`http://localhost:4200`), sign in, and click the 4 buttons under **Phase 2A: Reproduce Backend Issues (Before Solutions)**.

---

## Expected Failure Signatures (BEFORE Fixes)

1. **Promo Race (`POST /api/v1/lab/promo-race?code=DISCOVER20&quota=5&threads=20`)**
   * **Bug:** `PromoQuota` has no `@Version`, so concurrent transactions read stale `remaining_quota` and overwrite each other (**Lost Update**).
   * **What you see:** `succeededClaims` is far above `5` (often `15–20`), `oversoldBy > 0`, and `finalRemainingQuotaInDb` is inconsistent.
2. **PDF Pool Burst (`POST /api/v1/lab/pdf-burst?tasks=10`) & Sync PDF (`POST /api/v1/quotes/{id}/pdf`)**
   * **Bug:** `QuotePdfService.generateQuotePdfSync` blocks the Tomcat `http-nio-8081-exec-*` thread directly; `runNaivePdfBurst` uses `AbortPolicy` (`core=2, max=2, queue=2`).
   * **What you see:** `completedTasks: 4`, **`droppedTasks: 6`** with `RejectedExecutionException` (verified in `Phase2IssuesTest`).
3. **SQL `EXPLAIN (ANALYZE, BUFFERS)` (`GET /api/v1/lab/policies/explain?userId=user-042&status=ISSUED&days=30`)**
   * **Bug:** `orders.policies` has 120,000 rows and no composite B-Tree index on `(user_id, status, created_at DESC)`.
   * **What you see:** `hasSeqScan: true`, `Seq Scan on policies`, `Rows Removed by Filter: ~119,980`, and a `Sort` node.
4. **Catalog Stampede (`POST /api/v1/lab/catalog-stampede?threads=15`)**
   * **Bug:** `ProductCatalogService` has no Redis Cache-Aside and no mutex lock.
   * **What you see:** `concurrentRequests: 15`, **`dbQueriesExecuted: 15`** (verified in `Phase2IssuesTest`).
