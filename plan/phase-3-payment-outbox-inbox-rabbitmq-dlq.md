# Phase 3: Payment Flow & Distributed Systems (Outbox, Inbox, RabbitMQ DLQ)

## 1. Overview & Metadata

* **Goal:** Guarantee zero double charges, zero lost events, idempotent consumption, dead-letter recovery, and backward-compatible event evolution across `order-policy-service` (`8081`) and `fulfillment-analytics-service` (`8082`).
* **Prerequisites:** Phase 1 & Phase 2 complete; RabbitMQ running on `5672`/`15672`.
* **Estimated Effort:** 2–3 days.
* **Key Interview Topics Covered:** HTTP Idempotency-Key state machine, Transactional Outbox with `SELECT ... FOR UPDATE SKIP LOCKED`, RabbitMQ `TopicExchange` + `DLX`/`DLQ`, Idempotent Inbox (`ON CONFLICT DO NOTHING`), exponential retry + DLQ replay, backward-compatible event schema versioning (`v1` -> `v2`).

---

## 2. Architecture & Flow

```mermaid
sequenceDiagram
    autonumber
    participant SPA as Angular SPA
    participant ORD as order-policy-service (:8081)
    participant PG_O as Postgres (orders)
    participant RMQ as RabbitMQ (insurpay.events.exchange)
    participant FUL as fulfillment-analytics-service (:8082)
    participant PG_F as Postgres (fulfillment)

    SPA->>ORD: POST /api/v1/checkout (Idempotency-Key)
    ORD->>PG_O: Check/Insert idempotency_keys (UNIQUE)
    ORD->>PG_O: @Transactional: INSERT policies, payments, outbox_events (NEW)
    ORD-->>SPA: 202 Accepted (cached in idempotency_keys)
    loop Every 500ms (@Scheduled)
        ORD->>PG_O: SELECT ... FOR UPDATE SKIP LOCKED (LIMIT 50)
        ORD->>RMQ: Publish PaymentCompletedEvent (v1/v2)
        ORD->>PG_O: UPDATE outbox_events SET status='PUBLISHED'
    end
    RMQ->>FUL: Deliver to fulfillment.payment.queue
    FUL->>PG_F: INSERT INTO inbox_events ON CONFLICT DO NOTHING
    alt Flaky Gateway Failure (3x Retries Exhausted)
        RMQ->>RMQ: Route via insurpay.events.dlx -> fulfillment.payment.dlq
    end
```

---

## 3. Step-by-Step Implementation Plan

### Step 3.1: Idempotency Key State Machine (`order-policy-service`)
* **Flyway Migration (`V5__idempotency_and_outbox.sql`):**
  * `orders.idempotency_keys`:
    * `id UUID PK`, `user_id VARCHAR(64) NOT NULL`, `idempotency_key VARCHAR(128) NOT NULL`, `request_hash VARCHAR(64) NOT NULL`, `status VARCHAR(20) NOT NULL` (`IN_PROGRESS`, `COMPLETED`, `FAILED`), `http_status INT`, `response_body JSONB`, `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`.
    * `UNIQUE INDEX uq_user_idempotency_key ON orders.idempotency_keys (user_id, idempotency_key)`.
* **Behavior (`service/IdempotencyService.java`):**
  * Compute SHA-256 of canonical checkout payload.
  * Try inserting `IN_PROGRESS` row (`ON CONFLICT DO NOTHING` or catch `DataIntegrityViolationException`).
  * If row already exists:
    * If `request_hash` differs -> return `422 Unprocessable Entity` (key reused with different payload).
    * If `status == IN_PROGRESS` -> return `409 Conflict` (concurrent duplicate in flight).
    * If `status == COMPLETED` -> return cached `http_status` + `response_body` immediately without touching `payments` or `outbox_events`.

### Step 3.2: Transactional Outbox & `SKIP LOCKED` Poller (`order-policy-service`)
* **Table `orders.outbox_events` (`V5__idempotency_and_outbox.sql`):**
  * `id UUID PK`, `event_id UUID UNIQUE NOT NULL`, `aggregate_type VARCHAR(50) NOT NULL`, `aggregate_id UUID NOT NULL`, `event_type VARCHAR(100) NOT NULL`, `schema_version INT NOT NULL DEFAULT 1`, `payload JSONB NOT NULL`, `trace_context VARCHAR(255)`, `status VARCHAR(20) NOT NULL DEFAULT 'NEW'`, `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`, `published_at TIMESTAMPTZ`.
  * Partial index: `CREATE INDEX idx_outbox_new ON orders.outbox_events (created_at ASC) WHERE status = 'NEW';`.
* **Checkout Transaction (`service/CheckoutService.java`):**
  * Single `@Transactional` boundary inserts `orders.policies` (`PENDING`), `orders.payments` (`PENDING`), `orders.outbox_events` (`NEW`), and updates `orders.idempotency_keys` (`COMPLETED`).
* **Outbox Poller (`scheduler/OutboxPoller.java`):**
  * `@Scheduled(fixedDelay = 500)` + `@Transactional`:
  * Native query:
    ```sql
    SELECT * FROM orders.outbox_events
    WHERE status = 'NEW'
    ORDER BY created_at ASC
    LIMIT 50
    FOR UPDATE SKIP LOCKED
    ```
  * Publishes each event to `insurpay.events.exchange` with routing key `payment.completed.v1` (or `.v2`), message ID = `event_id`, and `CorrelationData` publisher confirm, then marks `status = 'PUBLISHED'`, `published_at = now()`.

### Step 3.3: Fulfillment Service, RabbitMQ Topology & DLX/DLQ (`services/fulfillment-analytics-service`)
* **Bootstrap Spring Boot 3.4+ service** on port `8082` with PostgreSQL (`fulfillment` schema), Flyway, Spring AMQP, and MongoDB starter (used in Phase 4).
* **RabbitMQ Topology (`config/RabbitMqConfig.java`):**
  * Main Topic Exchange: `insurpay.events.exchange`
  * Dead Letter Exchange: `insurpay.events.dlx` (Direct/Topic)
  * Main Queue: `fulfillment.payment.queue` with arguments:
    * `x-dead-letter-exchange: insurpay.events.dlx`
    * `x-dead-letter-routing-key: fulfillment.payment.dlq`
  * Dead Letter Queue: `fulfillment.payment.dlq` bound to `insurpay.events.dlx` with key `fulfillment.payment.dlq`.
* **Retry & DLQ Routing (`application.yml`):**
  * `spring.rabbitmq.listener.simple.retry.enabled: true`
  * `max-attempts: 3`, `initial-interval: 500ms`, `multiplier: 2.0`
  * Configure `RejectAndDontRequeueRecoverer` so messages exhausting 3 attempts are rejected (`requeue=false`) and routed to `fulfillment.payment.dlq`.
* **Idempotent Inbox (`V1__inbox_events.sql` & `messaging/PaymentEventListener.java`):**
  * `fulfillment.inbox_events`: `event_id UUID PK`, `event_type VARCHAR(100) NOT NULL`, `processed_at TIMESTAMPTZ NOT NULL DEFAULT now()`.
  * Inside `@Transactional`: execute `INSERT INTO fulfillment.inbox_events (event_id, event_type) VALUES (:eventId, :eventType) ON CONFLICT (event_id) DO NOTHING`.
  * If `0` rows affected -> log duplicate skipped and return cleanly (ACK).
  * If `1` row affected -> invoke `PaymentFulfillmentProcessor` (which checks toggleable flaky gateway). If processor throws, transaction rolls back `inbox_events` insert so retries/DLQ replays can reprocess!
* **Chaos Toggle & DLQ Replay (`controller/ChaosAndDlqController.java`):**
  * `POST /api/v1/internal/chaos/flaky-gateway?enabled=true&failureRate=0.5`
  * `POST /api/v1/admin/dlq/replay?maxMessages=10` -> drains messages from `fulfillment.payment.dlq` via `RabbitTemplate.receive("fulfillment.payment.dlq")` and republishes to `insurpay.events.exchange`.

### Step 3.4: Event Versioning (`v1` -> `v2`)
* **`PaymentCompletedEvent` (`schemaVersion: 1`):** `{ eventId, schemaVersion: 1, policyId, userId, productType, amount, currency, occurredAt }`.
* **Evolve to `v2`:** Add optional `currencyRate` (`BigDecimal`, nullable) and `settlementCurrency` (`String`, nullable), `schemaVersion: 2`.
* **Backward-Compatible Deserialization:**
  * `@JsonIgnoreProperties(ignoreUnknown = true)` on consumer DTO.
  * `EventUpcaster` normalizes `v1` -> `v2` (defaulting `currencyRate = BigDecimal.ONE`, `settlementCurrency = currency` when absent) before domain processing.

---

## 4. Hands-On Drills & Experiments

### Drill 3A: Duplicate Checkout Click / Network Retry
1. Send `POST /api/v1/checkout` twice with the same `Idempotency-Key` and identical payload.
2. **Verify:** Only 1 row in `orders.policies`, `orders.payments`, and `orders.outbox_events`; second call returns identical cached JSON.
3. Send a third call with the same `Idempotency-Key` but modified `coverageAmount` -> verify `422 Unprocessable Entity`.

### Drill 3B: Flaky Gateway -> Retries -> DLQ -> Replay
1. Enable chaos: `POST /api/v1/internal/chaos/flaky-gateway?enabled=true&failureRate=1.0`.
2. Trigger checkout. Observe 3 retry attempts in `fulfillment-analytics-service` logs, then inspect `fulfillment.payment.dlq` in RabbitMQ Management UI (`http://localhost:15672`) showing 1 message.
3. Verify `fulfillment.inbox_events` does **not** contain the failed `event_id` (rolled back).
4. Disable chaos (`enabled=false`), replay via RabbitMQ UI ("Move messages") or `POST /api/v1/admin/dlq/replay`, and verify `inbox_events` now records the `event_id`.

### Drill 3C: Mixed `v1` & `v2` Event Consumption
1. Publish a `v1` JSON payload directly via RabbitMQ UI and a `v2` payload via checkout.
2. Verify both deserialize and process without error.

---

## 5. Verification & Definition of Done (DoD)

- [ ] Duplicate `Idempotency-Key` returns cached response; mismatched payload returns `422`.
- [ ] Outbox poller uses `FOR UPDATE SKIP LOCKED` and publishes to `insurpay.events.exchange`.
- [ ] Forced consumer failure retries 3 times, lands on `fulfillment.payment.dlq`, and replays cleanly after recovery.
- [ ] Duplicate AMQP delivery is ignored via `inbox_events` `ON CONFLICT DO NOTHING`.
- [ ] Both `v1` and `v2` `PaymentCompletedEvent` payloads deserialize and process cleanly.

---

## 6. R1 Interview Talking Points & Pitfalls

* **Why `FOR UPDATE SKIP LOCKED`?** Allows multiple `order-policy-service` replicas to poll `outbox_events` concurrently without blocking each other or double-publishing the same row.
* **Why must `inbox_events` insert share the `@Transactional` boundary with business state?** If `inbox_events` were committed separately before a transient failure, a retry or DLQ replay would falsely treat the message as already processed.
* **Pitfall:** Always deploy consumer backward compatibility (`v1` + `v2` reader) *before* switching the producer to emit `v2` ("expand and contract").
