# Phase 4: Data Aggregation, Sync & MongoDB Dashboard Optimization

## 1. Overview & Metadata

* **Goal:** Implement CQRS read-model synchronization from the Fulfillment Service into MongoDB (`insurpay_read.policies_view`), optimize MongoDB compound/multikey indexes and aggregation pipelines, and build a high-performance Angular Policy Dashboard (`OnPush`, Signals, `@for track`, keyset pagination, live status updates).
* **Prerequisites:** Phase 3 complete (`fulfillment-analytics-service` consuming `PaymentCompletedEvent`).
* **Estimated Effort:** 2 days.
* **Key Interview Topics Covered:** CQRS eventual consistency, MongoDB polymorphic document modeling, compound & multikey indexes (`explain("executionStats")`), aggregation pipelines, cursor/keyset vs. offset pagination, SSE vs. polling, Angular `OnPush` + Signals + `@for track`.

---

## 2. Architecture & Flow

```mermaid
flowchart LR
    FUL[fulfillment-analytics-service :8082] -->|Atomic $set / $push| MDB[(MongoDB: insurpay_read.policies_view)]
    MDB -->|Keyset Pagination + Aggregation| API[GET /api/v1/dashboard/*]
    FUL -->|SseEmitter / Status Stream| SSE[GET /api/v1/dashboard/events]
    API --> SPA[Angular Policy Dashboard :4200]
    SSE --> SPA
```

---

## 3. Step-by-Step Implementation Plan

### Step 3.1: MongoDB Read-Model Schema (`fulfillment-analytics-service`)
* **Collection:** `insurpay_read.policies_view`
* **Document Structure (`document/PolicyViewDocument.java`):**
  * `_id` (`String` / `policyId` UUID)
  * `userId` (`String`), `userProfile` (`{ fullName, email }`)
  * `productType` (`HEALTH` | `AUTO` | `TRAVEL`)
  * `status` (`PENDING` | `ISSUED` | `CANCELLED`)
  * `premiumAmount` (`BigDecimal`), `currency` (`String`), `issuedAt` (`Instant`)
  * `tags` (`List<String>`, e.g., `["PROMO_DISCOVER20", "ONLINE_CHECKOUT"]`)
  * Polymorphic `coverage` sub-document (`CoverageDetails` interface with `@JsonTypeInfo` / Spring Data `@TypeAlias`):
    * `HealthCoverage`: `{ planTier, deductible, includesDental }`
    * `AutoCoverage`: `{ vehicleVin, makeModel, comprehensive }`
    * `TravelCoverage`: `{ destinationRegion, tripStartDate, tripEndDate, medicalLimit }`
  * Embedded `paymentHistory` (`List<PaymentHistoryEntry>`): `{ paymentId, eventId, amount, currencyRate, paidAt, status }`.
* **CQRS Projector (`service/PolicyReadModelProjector.java`):**
  * On `PaymentCompletedEvent`, execute atomic MongoDB `upsert` (`MongoTemplate.upsert` with `Update`):
    * `$set`: `status = "ISSUED"`, `issuedAt`, `userProfile`, `coverage`, `premiumAmount`
    * `$addToSet` / guarded `$push`: append to `paymentHistory` only if `paymentHistory.eventId != eventId` (defense-in-depth idempotency).

### Step 3.2: MongoDB Indexes & Aggregation Pipeline
* **Indexes (`config/MongoIndexConfig.java` or `infra/mongo/init.js`):**
  1. **Compound Index for Keyset Pagination:**
     `{ userId: 1, status: 1, issuedAt: -1, _id: -1 }`
  2. **Multikey Indexes:**
     `{ "paymentHistory.paymentId": 1 }` and `{ "tags": 1 }`
* **Aggregation Pipeline (`repository/PolicyDashboardRepository.java`):**
  * `GET /api/v1/dashboard/summary` (scoped to authenticated `userId`):
    * `$match`: `{ userId: <userId> }`
    * `$facet`:
      * `overall`: `$group` computing `totalPolicies`, `issuedCount`, `pendingCount`, `totalPremium`
      * `byProductType`: `$group` by `$productType` computing `count` and `sumPremium`

### Step 3.3: Keyset Pagination & Live Status API (`controller/DashboardController.java`)
* **Cursor/Keyset Pagination Endpoint:**
  * `GET /api/v1/dashboard/policies?status=ISSUED&productType=HEALTH&cursor=<base64>&limit=20`
  * Cursor encodes `(issuedAt, _id)` of the last returned item in Base64.
  * Query predicate when cursor is present:
    `(issuedAt < cursor.issuedAt) OR (issuedAt == cursor.issuedAt AND _id < cursor._id)`
  * Fetch `limit + 1` documents to compute `hasNext` without running an expensive `countDocuments()`.
  * Response: `{ items: [...], nextCursor: "...", hasNext: true/false }`.
* **Live Status Updates:**
  * `GET /api/v1/dashboard/stream` returning `SseEmitter` pushing `PolicyStatusEvent { policyId, status, issuedAt }` when `PolicyReadModelProjector` transitions a policy to `ISSUED`.

### Step 3.4: Angular Policy Dashboard (`frontend/insurpay-web`)
* **Dashboard Feature (`src/app/features/dashboard/dashboard.component.ts`):**
  * `ChangeDetectionStrategy.OnPush` on all dashboard and row components.
  * **Signals State (`DashboardStore` / service):**
    * `policies = signal<PolicyView[]>([])`
    * `summary = signal<DashboardSummary | null>(null)`
    * `statusFilter = signal<string>('ALL')`
    * `nextCursor = signal<string | null>(null)`
    * `issuedCount = computed(() => this.policies().filter(p => p.status === 'ISSUED').length)`
  * **Optimistic UI:** After checkout returns `202 Accepted`, prepend a `PENDING` policy row to `policies` immediately; when SSE (or fallback smart RxJS polling via `timer` + `switchMap` + `takeWhile(p => p.status === 'PENDING')` + `takeUntilDestroyed()`) receives `ISSUED`, update that item's Signal state in place.
  * **Template:** Render list with `@for (policy of policies(); track policy.policyId)` and polymorphic coverage badge/details via `@switch (policy.productType)`.

---

## 4. Hands-On Drills & Experiments

### Drill 4A: MongoDB `explain("executionStats")` Verification
1. Seed 50,000+ documents into `insurpay_read.policies_view` (via `scripts/seed-mongo.js`).
2. Run `db.policies_view.find({ userId: "user-042", status: "ISSUED" }).sort({ issuedAt: -1, _id: -1 }).limit(20).explain("executionStats")` in `mongosh`.
3. **Verify:** `winningPlan.stage` is `IXSCAN` (using `userId_1_status_1_issuedAt_-1__id_-1`), `totalDocsExamined == 20`, and no in-memory `SORT` stage.
4. Run a multikey query on `tags` and verify `IXSCAN` on `tags_1` (`isMultiKey: true`).

### Drill 4B: Angular DevTools Profiler Check
1. Open Angular DevTools -> Profiler, trigger an SSE status update for 1 `PENDING` policy in a list of 50 policies.
2. **Verify:** `OnPush` + `@for (...; track policy.policyId)` updates only the single changed row without tearing down/re-rendering the other 49 DOM nodes.

---

## 5. Verification & Definition of Done (DoD)

- [ ] Completing checkout in Phase 3 automatically projects a polymorphic document into `insurpay_read.policies_view` with `status: "ISSUED"` and `paymentHistory`.
- [ ] `GET /api/v1/dashboard/summary` returns accurate aggregation totals by product line.
- [ ] `GET /api/v1/dashboard/policies` paginates via Base64 `(issuedAt, _id)` cursor with `IXSCAN` verified in `mongosh`.
- [ ] Angular Dashboard displays summary KPIs, filter controls, optimistic `PENDING` row, and live transition to `ISSUED` with `OnPush` + Signals + `@for track`.

---

## 6. R1 Interview Talking Points & Pitfalls

* **Why Keyset Pagination over `skip()`/`limit()`?** `skip(N)` forces MongoDB (or SQL `OFFSET`) to scan and discard `N` index/document entries, degrading linearly with page depth and causing duplicate/skipped rows when new policies are inserted. Keyset `(issuedAt, _id)` stays $O(\log N)$ regardless of page depth.
* **Why MongoDB for the Read Side?** Insurance products have distinct coverage shapes (`Health`, `Auto`, `Travel`); storing them as polymorphic embedded documents avoids multi-table joins and enables single-query dashboard reads.
* **Pitfall:** Omitting `_id` as a tie-breaker in keyset pagination when two policies share the exact same `issuedAt` timestamp causes missed records on page boundaries.
