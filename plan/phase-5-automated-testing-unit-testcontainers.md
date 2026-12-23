# Phase 5: Automated Testing (Unit & Testcontainers)

## 1. Overview & Metadata

* **Goal:** Build fast, deterministic unit tests for domain logic and production-grade `@SpringBootTest` integration suites backed by real PostgreSQL, MongoDB, Redis, and RabbitMQ Testcontainers.
* **Prerequisites:** Phases 1–4 complete; Docker daemon running for Testcontainers.
* **Estimated Effort:** 2 days.
* **Key Interview Topics Covered:** Test pyramid (fast unit vs. real-container integration), Spring Boot `@ServiceConnection`, singleton/reusable Testcontainers, Awaitility for async assertions, real DB concurrency testing, LocalStack for AWS SQS/SNS parity.

---

## 2. Architecture & Test Suite Layout

```mermaid
flowchart TB
    UT["Unit Tests (JUnit 5 + Mockito + AssertJ)<br/>No Spring Context, < 1s"]
    IT["Integration Tests (@SpringBootTest + @ServiceConnection + Awaitility)"]
    TC_PG[(PostgreSQLContainer)]
    TC_MG[(MongoDBContainer)]
    TC_RD[(Redis GenericContainer)]
    TC_MQ[(RabbitMQContainer)]

    IT --> TC_PG
    IT --> TC_MG
    IT --> TC_RD
    IT --> TC_MQ
```

---

## 3. Step-by-Step Implementation Plan

### Step 3.1: Unit Tests (JUnit 5 + Mockito + AssertJ)
Create pure unit tests (no `@SpringBootTest`, no Docker) in both services:
* **`PremiumCalculatorTest` (`order-policy-service`):**
  * Parameterized tests (`@ParameterizedTest`, `@CsvSource`) covering `HEALTH`, `AUTO`, and `TRAVEL` base rates, applicant age brackets, and promo discount rounding (`RoundingMode.HALF_UP`).
  * Edge cases: invalid age (`< 18` or `> 100`), zero/negative coverage amount.
* **`IdempotencyStateMachineTest` (`order-policy-service`):**
  * Mocks `IdempotencyKeyRepository` to verify: new key -> `IN_PROGRESS` -> `COMPLETED`; duplicate key with matching hash -> returns cached response; duplicate key with mismatched hash -> throws `IdempotencyPayloadMismatchException`; concurrent `IN_PROGRESS` -> throws `IdempotencyInFlightException`.
* **`EventVersionMapperTest` (`fulfillment-analytics-service`):**
  * Deserializes `PaymentCompletedEvent` `v1` JSON (without `currencyRate`/`settlementCurrency`) and verifies `EventUpcaster` defaults `currencyRate = 1` and `settlementCurrency = currency`.
  * Deserializes `v2` JSON with extra unknown fields and verifies `@JsonIgnoreProperties(ignoreUnknown = true)` tolerance.

### Step 3.2: Shared Testcontainers Infrastructure (`@ServiceConnection`)
* **Dependencies (`pom.xml`):** `spring-boot-testcontainers`, `org.testcontainers:junit-jupiter`, `org.testcontainers:postgresql`, `org.testcontainers:mongodb`, `org.testcontainers:rabbitmq`, `org.awaitility:awaitility`.
* **Shared Base Class (`AbstractIntegrationTest.java`):**
  * Declare static `@ServiceConnection` containers so Spring Boot auto-wires JDBC, MongoDB, Redis, and RabbitMQ properties without manual `@DynamicPropertySource` boilerplate (except Redis `GenericContainer` if using standard `redis:7-alpine` with `@ServiceConnection(name = "redis")`):
    * `PostgreSQLContainer<>("postgres:16-alpine")`
    * `MongoDBContainer("mongo:7")`
    * `GenericContainer<>("redis:7-alpine").withExposedPorts(6379)`
    * `RabbitMQContainer("rabbitmq:3-management-alpine")`
  * Disable/mock JWT validation in test profile (`@TestConfiguration` `JwtDecoder` stub or `SecurityMockMvcRequestPostProcessors.jwt()`) so integration tests focus on persistence, locking, caching, and messaging.

### Step 3.3: Integration Test Suites
1. **Suite 1 — Full Async E2E Pipeline (`CheckoutToReadModelIT`):**
   * Call `POST /api/v1/checkout` with `Idempotency-Key`.
   * Assert PostgreSQL `orders.policies` (`PENDING`), `orders.payments`, and `orders.outbox_events` (`NEW`) are persisted.
   * Use `Awaitility.await().atMost(Duration.ofSeconds(10))` to verify:
     * `orders.outbox_events.status` transitions to `PUBLISHED`.
     * `fulfillment.inbox_events` records `event_id`.
     * MongoDB `insurpay_read.policies_view` contains the projected document with `status == "ISSUED"` and 1 `paymentHistory` entry.
2. **Suite 2 — Real PostgreSQL Optimistic Locking Contention (`PromoQuotaContentionIT`):**
   * Seed `promo_quotas` with `remaining_quota = 5`.
   * Launch 20 threads via `ExecutorService` + `CountDownLatch` calling `promoQuotaService.claimPromo(...)`.
   * Assert exact count: `successCount == 5`, `failureCount == 15`, `remaining_quota == 0`.
3. **Suite 3 — Inbox Idempotency & RabbitMQ DLQ (`InboxAndDlqIT`):**
   * **Idempotency:** Publish the exact same `PaymentCompletedEvent` (`eventId`) twice to `insurpay.events.exchange`; assert `inbox_events` has 1 row and `policies_view.paymentHistory` has length `1`.
   * **DLQ:** Enable flaky gateway (`failureRate = 1.0`), publish a new event, and assert with Awaitility that after 3 retries the message arrives in `fulfillment.payment.dlq` and `inbox_events` has `0` rows for that `eventId`.
4. **Suite 4 — Redis Cache-Aside (`ProductCatalogCacheIT`):**
   * Spy on `ProductRepository`. First `GET /api/v1/products` invokes DB once and populates Redis key `catalog:products:v1`. Second call hits Redis (`verify(productRepo, times(1))`). Admin update evicts key; third call hits DB again.

---

## 4. R1 Interview Note: AWS SQS/SNS Parity with `LocalStackContainer`

> [!NOTE]
> In the Discovermarket R1 interview, be ready to explain that replacing RabbitMQ with AWS SQS/SNS requires **no architectural change** to the test strategy: swap `RabbitMQContainer` for `LocalStackContainer` (`org.testcontainers:localstack`) with `Service.SQS` / `Service.SNS`, create the topic/queue/DLQ in `@BeforeAll`, and wire the endpoint via `@DynamicPropertySource`.

---

## 5. Verification & Definition of Done (DoD)

- [ ] `mvn test` runs all pure unit tests in `< 5` seconds without Docker.
- [ ] `mvn verify` runs all 4 Testcontainers integration suites (`CheckoutToReadModelIT`, `PromoQuotaContentionIT`, `InboxAndDlqIT`, `ProductCatalogCacheIT`) against real containers and passes 100% with zero skipped assertions.

---

## 6. R1 Interview Talking Points & Pitfalls

* **Why Testcontainers over H2 / Embedded Mongo?** H2 does not faithfully emulate PostgreSQL `FOR UPDATE SKIP LOCKED`, `ON CONFLICT DO NOTHING`, JSONB operators, or real MVCC `OptimisticLockingFailureException` behavior.
* **Pitfall:** Creating a new container per test class explodes CI runtime and exhausts Docker ports; use singleton static containers or Testcontainers reusable mode so all `*IT` classes share one container set and clean data between tests.
