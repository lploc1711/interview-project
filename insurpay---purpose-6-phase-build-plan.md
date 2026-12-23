# InsurPay: Purpose & 6-Phase Build Plan

**Target:** Discovermarket R1 Fullstack Technical Interview Preparation (Senior Java / Spring Boot + Angular)

---

## 1. Purpose & Objectives

InsurPay is a local-first Mini Insurance Checkout & Policy Dashboard designed to provide hands-on, end-to-end mastery of every technical requirement expected in the Discovermarket R1 screen.

* **True Fullstack Ownership (BE + FE):** Addresses the R1 expectation that 20–30% frontend exposure is insufficient by requiring independent Angular feature ownership alongside Senior-level Spring Boot backend architecture.
* **Domain Alignment:** Mirrors a real Insurtech B2B2C workflow (quote generation, payment checkout, policy issuance, and live policy dashboard).
* **Production-Grade Patterns:** Moves beyond textbook theory by implementing concurrency controls, idempotent payment processing, Transactional Outbox/Inbox, Dead Letter Queues (DLX/DLQ), distributed tracing, and Testcontainers integration tests locally via Docker Compose.
* **Polyglot Persistence (PostgreSQL + MongoDB):** Uses PostgreSQL on the write side for strict ACID transactions, optimistic locking, idempotency, and outbox polling, paired with MongoDB on the read side for denormalized, polymorphic insurance policy documents and fast dashboard aggregations.

---

## 2. System Architecture Overview

| Component | Tech Stack | Interview Requirements Covered |
| :--- | :--- | :--- |
| **Frontend SPA** | Angular (Standalone, Signals, RxJS) | FE fundamentals, state management, HTTP interceptors, CORS, optimistic UI, FE–BE debugging |
| **Auth & Edge** | Keycloak (Docker) + Spring Security Resource Server | OAuth2/OIDC (Auth Code + PKCE), JWT validation, SSO, RBAC |
| **Order/Policy Service** | Spring Boot 3, PostgreSQL, Redis, RabbitMQ | REST API design, `@Version` optimistic locking, thread pools, SQL indexing, Redis caching, Transactional Outbox, Idempotency |
| **Fulfillment & Analytics Service** | Spring Boot 3, RabbitMQ (AMQP), PostgreSQL, MongoDB | Inbox pattern, DLX/DLQ & retries, event versioning (`v1`/`v2`), NoSQL schema design & aggregation, CQRS data sync |
| **Observability & Testing** | OpenTelemetry + Datadog (or Jaeger/Loki), JUnit 5, Testcontainers | Trace ID propagation (FE $\rightarrow$ BE $\rightarrow$ RabbitMQ), centralized JSON logging, automated integration testing |

---

## 3. 6-Phase Build Plan

### Phase 1: Local Infra, Auth & FE–BE Vertical Slice

**Goal:** Establish end-to-end authentication and fullstack request flow from day one.

* **Docker Compose Stack:** Spin up PostgreSQL, MongoDB, Redis, Keycloak, and RabbitMQ (with Management UI enabled on port `15672`).
* **Authentication (OAuth2/OIDC):** Configure a Keycloak realm with a public client for Angular (Authorization Code + PKCE) and a bearer-only resource server config for Spring Boot.
* **Angular SPA Checkout Screen:** Build a Policy Quote & Checkout flow. Implement an HTTP Interceptor to attach JWTs and handle `401` token refresh cleanly (queuing concurrent failing requests via RxJS `BehaviorSubject` to prevent refresh storms). Generate UUIDs for `Idempotency-Key` and `X-Correlation-Id` headers on submission.
* **Debugging Drill:** Intentionally misconfigure CORS and expire the JWT mid-session; trace preflight `OPTIONS` failures and token refresh race conditions in Chrome DevTools.

### Phase 2: Core Backend, Concurrency & Database Tuning

**Goal:** Master Spring Boot concurrency, thread pool tuning, SQL query optimization, and caching.

* **Optimistic Locking:** Add a limited "Promo Quota" or "Policy Version" entity with JPA `@Version`. Run a concurrent load test (20 threads competing for 5 quotas via `ExecutorService`) to trigger `OptimisticLockingFailureException` and implement safe retry logic.
* **Thread Pools:** Configure a dedicated `@Async` `ThreadPoolTaskExecutor` for non-blocking tasks (e.g., PDF quote generation) with explicit `corePoolSize`, `maxPoolSize`, `queueCapacity`, and `CallerRunsPolicy`.
* **SQL Indexing & Caching:** Seed 100,000+ dummy policies in PostgreSQL. Run `EXPLAIN ANALYZE` on a multi-column filter query (`status`, `created_at`, `user_id`), add a composite B-Tree index, and compare execution plans. Implement Redis Cache-Aside for product catalogs with short TTL / mutex protection against cache stampede.

### Phase 3: Payment Flow & Distributed Systems (Outbox, Inbox, RabbitMQ DLQ)

**Goal:** Guarantee data consistency and fault tolerance across asynchronous microservices.

* **Idempotency:** Persist incoming `Idempotency-Key` values in a unique-indexed PostgreSQL table. Return cached original responses on duplicate checkout clicks or network retries to prevent double charges.
* **Transactional Outbox:** Save the `PENDING` payment and insert an `outbox_events` record within the same `@Transactional` boundary. Build a background poller using `SELECT ... FOR UPDATE SKIP LOCKED` to publish events to a RabbitMQ `TopicExchange` (`insurpay.events.exchange`).
* **Inbox & RabbitMQ DLX/DLQ:** In the Fulfillment Service, record processed `event_id` values in an `inbox_events` table (`ON CONFLICT DO NOTHING`) for idempotent consumption. Add a toggleable flaky gateway (50% failure rate), configure Spring AMQP retry (`max-attempts: 3`) with a Dead Letter Exchange (`DLX`) routing rejected messages to a Dead Letter Queue (`fulfillment.payment.dlq`), and inspect/replay failed messages via the RabbitMQ Management UI or an admin endpoint.
* **Event Versioning:** Version `PaymentCompletedEvent` with `schemaVersion: 1`, then evolve to `v2` (e.g., adding optional `currencyRate`) while maintaining backward-compatible Jackson deserialization.

### Phase 4: Data Aggregation, Sync & MongoDB Dashboard Optimization

**Goal:** Implement CQRS read-model synchronization into MongoDB and high-performance Angular rendering.

* **CQRS / MongoDB Read-Model Sync:** Upon payment completion, project a denormalized policy document (user profile, polymorphic coverage details for Health/Auto/Travel, and embedded payment history) into a **MongoDB** `policies_view` collection. Create compound and multikey indexes in MongoDB and build an aggregation pipeline for user policy summaries.
* **Angular Policy Dashboard:** Query the aggregated MongoDB read model with cursor/keyset pagination, filter controls, and live status updates (polling or SSE) for `PENDING` $\rightarrow$ `ISSUED` transitions.
* **FE Performance:** Apply `OnPush` change detection, Angular Signals for local state, and `track` expressions in `@for` loops to eliminate unnecessary DOM re-renders.

### Phase 5: Automated Testing (Unit & Testcontainers)

**Goal:** Build production-grade test coverage against real infrastructure.

* **Unit Tests (JUnit 5 + Mockito):** Test pure domain logic (premium calculations, idempotency state machine, event version mappers).
* **Integration Tests (Testcontainers):** Spin up real **PostgreSQL**, **MongoDB**, **Redis**, and **RabbitMQ** (`RabbitMQContainer`) containers in `@SpringBootTest` suites using Spring Boot `@ServiceConnection` to verify the full Outbox $\rightarrow$ RabbitMQ $\rightarrow$ Inbox $\rightarrow$ MongoDB Read Model pipeline and real database optimistic locking contention. *(Note for R1 interview: explain that `LocalStackContainer` follows the exact same Testcontainers pattern when testing AWS SQS/SNS queues).*

### Phase 6: Observability, Tracing & AI Workflow

**Goal:** Demonstrate production troubleshooting readiness and disciplined AI tool usage.

* **Distributed Tracing:** Integrate Micrometer Tracing + OpenTelemetry (or Datadog Java Agent). Propagate `traceparent` / `X-Trace-Id` from Angular $\rightarrow$ Order Service $\rightarrow$ Outbox metadata $\rightarrow$ RabbitMQ AMQP message headers $\rightarrow$ Fulfillment Service. Output structured JSON logs with `traceId` and `spanId` in MDC.
* **Troubleshooting Drill:** Deliberately introduce an N+1 JPA query or unindexed MongoDB query, then isolate the latency bottleneck using Trace IDs across centralized logs and trace waterfalls.
* **AI Coding Tools:** Use AI coding tools to scaffold Docker Compose, Angular forms, and Testcontainers boilerplate, while documenting concrete bugs caught during review (e.g., missing `@Transactional` boundaries, unindexed MongoDB/SQL fields, or RxJS subscription leaks).

---

## 4. Polyglot Architecture & R1 Interview Framing

* **Write Side (PostgreSQL):** Handles financial transactions, idempotency keys, optimistic locking (`@Version`), and Transactional Outbox polling (`SELECT ... FOR UPDATE SKIP LOCKED`) where multi-table ACID guarantees and strict constraints are non-negotiable.
* **Read Side (MongoDB):** Stores pre-aggregated, polymorphic insurance policy documents (`Health`, `Auto`, `Travel`) optimized for single-query dashboard reads, flexible schema evolution per product line, and native atomic document updates (`$push`, `$set`).
* **Data Synchronization:** Kept eventually consistent via the Transactional Outbox $\rightarrow$ RabbitMQ $\rightarrow$ Idempotent Inbox pipeline, preventing dual-write inconsistencies between PostgreSQL and MongoDB.