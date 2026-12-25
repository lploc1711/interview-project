# Phase 3: Payment Flow & Distributed Systems (Outbox, Inbox, RabbitMQ DLQ) — Implementation Notes

* **Status:** `Completed`
* **Date Completed:** `2026-12-25`
* **Build Plan:** [phase-3-payment-outbox-inbox-rabbitmq-dlq.md](../plan/phase-3-payment-outbox-inbox-rabbitmq-dlq.md)
* **R1 Requirements Covered:** Distributed Systems (Idempotency Keys, Transactional Outbox `FOR UPDATE SKIP LOCKED`, Idempotent Inbox `ON CONFLICT DO NOTHING`, RabbitMQ `DLX`/`DLQ` + exponential retry + replay, backward-compatible event versioning `v1` ↔ `v2`), System Design (2-service event-driven payment checkout flow)

---

## 1. Implemented Files Inventory

| Root File Path | Component / Layer | Responsibility & Key Symbols |
| :--- | :--- | :--- |
| [V5__payments_table.sql](../services/order-policy-service/src/main/resources/db/migration/V5__payments_table.sql) | `order-policy-service` | Creates `orders.payments` |
| [V6__idempotency_keys.sql](../services/order-policy-service/src/main/resources/db/migration/V6__idempotency_keys.sql) | `order-policy-service` | Creates `orders.idempotency_keys` with `UNIQUE (user_id, idempotency_key)` |
| [V7__outbox_events.sql](../services/order-policy-service/src/main/resources/db/migration/V7__outbox_events.sql) | `order-policy-service` | Creates `orders.outbox_events` with partial index `WHERE status = 'NEW'` |
| [IdempotencyKeyRepository.java](../services/order-policy-service/src/main/java/com/insurpay/order/repository/IdempotencyKeyRepository.java) | `order-policy-service` | Atomic `INSERT ... ON CONFLICT DO NOTHING` (`tryInsertInProgress`) |
| [IdempotencyService.java](../services/order-policy-service/src/main/java/com/insurpay/order/service/IdempotencyService.java) | `order-policy-service` | SHA-256 `request_hash`, cached `COMPLETED` response return, `422` payload mismatch, `409` in-flight conflict |
| [OutboxEventRepository.java](../services/order-policy-service/src/main/java/com/insurpay/order/repository/OutboxEventRepository.java) | `order-policy-service` | `SELECT ... WHERE status = 'NEW' ORDER BY created_at ASC LIMIT :batchSize FOR UPDATE SKIP LOCKED` |
| [CheckoutService.java](../services/order-policy-service/src/main/java/com/insurpay/order/service/CheckoutService.java) | `order-policy-service` | Single ACID commit writing `policies` + `payments` + `outbox_events (NEW)` + `idempotency_keys (COMPLETED)` |
| [OutboxPoller.java](../services/order-policy-service/src/main/java/com/insurpay/order/scheduler/OutboxPoller.java) | `order-policy-service` | `@Scheduled(fixedDelay = 500)` poller publishing to `insurpay.events.exchange` and keeping `NEW` on broker outages |
| [RabbitMqConsumerConfig.java](../services/fulfillment-analytics-service/src/main/java/com/insurpay/fulfillment/config/RabbitMqConsumerConfig.java) | `fulfillment-analytics-service` | Declares `insurpay.events.exchange`, `insurpay.events.dlx`, `fulfillment.payment.queue` (with `x-dead-letter-exchange`), and `fulfillment.payment.dlq` |
| [V1](../services/fulfillment-analytics-service/src/main/resources/db/migration/V1__fulfillment_records_no_inbox.sql), [V2](../services/fulfillment-analytics-service/src/main/resources/db/migration/V2__inbox_events.sql), [V3](../services/fulfillment-analytics-service/src/main/resources/db/migration/V3__fulfillment_currency_columns.sql) | `fulfillment-analytics-service` | Creates `fulfillment.fulfillment_records`, `fulfillment.inbox_events (event_id PK)`, and v2 multi-currency columns |
| [InboxEventRepository.java](../services/fulfillment-analytics-service/src/main/java/com/insurpay/fulfillment/repository/InboxEventRepository.java) | `fulfillment-analytics-service` | Atomic `INSERT INTO fulfillment.inbox_events ... ON CONFLICT (event_id) DO NOTHING` |
| [PaymentEventUpcaster.java](../services/fulfillment-analytics-service/src/main/java/com/insurpay/fulfillment/messaging/PaymentEventUpcaster.java) | `fulfillment-analytics-service` | Parses `v1` (defaults `currencyRate=1`, `settlementCurrency=currency`), `v2`, and ignores unknown future `v3+` fields |
| [PaymentEventListener.java](../services/fulfillment-analytics-service/src/main/java/com/insurpay/fulfillment/messaging/PaymentEventListener.java) | `fulfillment-analytics-service` | `@Transactional` AMQP consumer combining upcasting, inbox deduplication, flaky gateway hook, and `FulfillmentRecord` persistence |
| [DlqReplayService.java](../services/fulfillment-analytics-service/src/main/java/com/insurpay/fulfillment/service/DlqReplayService.java) & [AdminDlqController.java](../services/fulfillment-analytics-service/src/main/java/com/insurpay/fulfillment/controller/AdminDlqController.java) | `fulfillment-analytics-service` | `ADMIN`-protected `GET /api/v1/admin/dlq/stats` and `POST /api/v1/admin/dlq/replay` |
| [simulate-phase3-issues.js](../e2e/src/phase3/simulate-phase3-issues.js) | `e2e` | Step-by-step Axios verification (`phase3:1`, `phase3:2`, `phase3:3a`, `phase3:3b`, `phase3:4`, `phase3-issues`) |

---

## 2. End-to-End Code & Data Flow Walkthrough

1. **Idempotent Checkout (`CheckoutService` + `IdempotencyService`):**
   * Computes canonical `SHA-256` `request_hash` and atomically claims `(user_id, idempotency_key)` as `IN_PROGRESS` (`REQUIRES_NEW`).
   * Duplicate key with matching hash & `COMPLETED` returns the cached `202` response immediately; mismatched payload returns `422`; in-flight duplicate returns `409`.
2. **Atomic Transactional Outbox (`CheckoutService` → `OutboxPoller`):**
   * One PostgreSQL transaction commits `orders.policies`, `orders.payments`, `orders.outbox_events (NEW)`, and `orders.idempotency_keys (COMPLETED)`.
   * Every `500 ms`, `OutboxPoller` locks up to 50 `NEW` rows via `FOR UPDATE SKIP LOCKED`, publishes raw JSON to `insurpay.events.exchange`, and sets `status = 'PUBLISHED'`. Outages keep `status = 'NEW'` for automatic recovery.
3. **Idempotent Inbox, Retries, DLX/DLQ & Replay (`PaymentEventListener` + `DlqReplayService`):**
   * Listener parses `v1`/`v2` via `PaymentEventUpcaster`, then inserts `event_id` into `fulfillment.inbox_events` (`ON CONFLICT DO NOTHING`) inside `@Transactional`.
   * Duplicates return immediately (`0` rows affected). Gateway failures roll back `inbox_events`, trigger 3× exponential retry (`400ms → 800ms`), and route exhausted messages via `insurpay.events.dlx` to `fulfillment.payment.dlq`.
   * Once recovered, `POST /api/v1/admin/dlq/replay` (or RabbitMQ UI) strips `x-death` headers and republishes cleanly.

---

## 3. Key Design Decisions & R1 Interview Trade-offs

* **Why `WHERE status = 'NEW'` partial index on `orders.outbox_events`?** Keeps the polling index tiny (only active un-published rows) even after millions of `PUBLISHED` events accumulate.
* **Why RabbitMQ immutable queue arguments matter:** Adding `x-dead-letter-exchange` to an existing queue requires deleting/recreating the queue (or blue/green queue migration) to avoid `PRECONDITION_FAILED`.
* **Cloud Bridge (RabbitMQ ↔ AWS SNS/SQS):** The exact same Outbox → Broker → Idempotent Inbox → DLQ architecture maps 1-to-1 to AWS SNS + SQS with `RedrivePolicy` (`maxReceiveCount: 3`, `deadLetterTargetArn`).

---

## 4. Verification Evidence

```powershell
mvn -f services/order-policy-service/pom.xml clean test         # 13/13 passed
mvn -f services/fulfillment-analytics-service/pom.xml clean test # 3/3 passed
npm.cmd --prefix e2e run phase3-issues                           # verifies all 5 scenarios end-to-end
```

---

## 5. Self-Check Study Questions

1. Why does `IdempotencyService` store a `SHA-256` `request_hash` instead of just checking `idempotency_key`?
2. Why is neither "publish to RabbitMQ before DB commit" nor "publish after DB commit" safe without a Transactional Outbox?
3. What does `FOR UPDATE SKIP LOCKED` do when 3 replicas of `order-policy-service` poll `orders.outbox_events` simultaneously?
4. Why MUST `fulfillment.inbox_events` insert execute inside the exact same `@Transactional` method as the business write & gateway call?
5. Explain how Spring AMQP's `retry.enabled=true` + `default-requeue-rejected=false` works together with RabbitMQ `x-dead-letter-exchange`.
6. Why must you deploy the tolerant consumer (`@JsonIgnoreProperties(ignoreUnknown = true)` + upcaster) *before* deploying a `v2` producer?
