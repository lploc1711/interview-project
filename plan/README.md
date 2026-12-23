# InsurPay — Build Plan Index

**Target:** Discovermarket R1 Fullstack Technical Interview Preparation (Senior Java 21 / Spring Boot 3.4+ + Angular 19+ Standalone/Signals/RxJS)

InsurPay is a local-first **Mini Insurance Checkout & Policy Dashboard** built to demonstrate production-grade fullstack ownership across Angular, Spring Boot, OAuth2/OIDC, PostgreSQL, MongoDB, Redis, RabbitMQ, Testcontainers, and OpenTelemetry.

---

## 1. Polyglot Architecture & Data Sync Summary

| Layer | Technology | Responsibility |
| :--- | :--- | :--- |
| **Frontend SPA** | Angular 19+ (Standalone, Signals, RxJS, `OnPush`) | Quote & checkout flow, OAuth2 PKCE auth, 401 refresh queuing, optimistic UI, keyset-paginated dashboard |
| **Auth & Edge** | Keycloak (Docker) + Spring Security Resource Server | OAuth2/OIDC Authorization Code + PKCE (`S256`), JWT validation, RBAC (`CUSTOMER`, `ADMIN`) |
| **Write Side** | PostgreSQL (`orders` & `fulfillment` schemas) | Financial transactions, `@Version` optimistic locking, idempotency keys, Transactional Outbox (`FOR UPDATE SKIP LOCKED`), Idempotent Inbox (`ON CONFLICT DO NOTHING`) |
| **Read Side** | MongoDB (`insurpay_read.policies_view`) | Denormalized polymorphic policy documents (`Health`, `Auto`, `Travel`), embedded payment history, compound/multikey indexes, aggregation pipelines |
| **Cache & Messaging** | Redis + RabbitMQ (`TopicExchange` + `DLX`/`DLQ`) | Product catalog Cache-Aside with stampede protection; async Outbox -> Inbox event delivery with retries and dead-letter replay |
| **Observability & QA** | OpenTelemetry, Jaeger, Loki, Grafana, JUnit 5, Testcontainers | End-to-end W3C `traceparent` propagation (FE -> BE -> AMQP -> DB), structured JSON logs, real-container integration suites |

---

## 2. Monorepo Layout

```text
insurpay/
├── infra/
│   ├── docker-compose.yml              # Postgres, MongoDB, Redis, Keycloak, RabbitMQ (+ Phase 6 OTel/Jaeger/Loki/Grafana)
│   ├── keycloak/
│   │   └── insurpay-realm.json         # Realm, PKCE client, roles, test users
│   ├── postgres/
│   │   └── init.sql                    # Creates schemas: orders, fulfillment
│   ├── mongo/
│   │   └── init.js                     # Creates insurpay_read DB & baseline indexes
│   └── observability/                  # OTel Collector, Loki, Promtail, Grafana configs (Phase 6)
├── services/
│   ├── order-policy-service/           # Spring Boot 3.4+, Java 21, Maven, port 8081
│   └── fulfillment-analytics-service/  # Spring Boot 3.4+, Java 21, Maven, port 8082
├── frontend/
│   └── insurpay-web/                   # Angular 19+ Standalone SPA, port 4200
├── scripts/                            # SQL seeding, concurrency/load scripts, drill helpers
├── docs/                               # sql-tuning-results.md, drill logs, ai-review-log.md
└── plan/                               # Phase-by-phase build plans (this folder)
```

---

## 3. Port & Infrastructure Map

| Component | Port(s) | Key Identifiers / Credentials |
| :--- | :--- | :--- |
| **Angular SPA (`insurpay-web`)** | `4200` | `http://localhost:4200` |
| **Order / Policy Service** | `8081` | PostgreSQL schema `orders`, Redis, RabbitMQ producer |
| **Fulfillment & Analytics Service** | `8082` | PostgreSQL schema `fulfillment`, MongoDB `insurpay_read`, RabbitMQ consumer |
| **Keycloak** | `8080` | Realm `insurpay`, public PKCE client `insurpay-web`, roles `CUSTOMER`, `ADMIN` |
| **PostgreSQL** | `5432` | Database `insurpay`, schemas `orders` and `fulfillment` |
| **MongoDB** | `27017` | Database `insurpay_read`, collection `policies_view` |
| **Redis** | `6379` | Product catalog Cache-Aside & stampede mutex locks |
| **RabbitMQ** | `5672` (AMQP), `15672` (UI) | Exchange `insurpay.events.exchange`, DLX `insurpay.events.dlx`, DLQ `fulfillment.payment.dlq` |
| **Observability (Phase 6)** | `4317`/`4318` (OTel), `16686` (Jaeger), `3100` (Loki), `3000` (Grafana) | W3C `traceparent` + `X-Correlation-Id` |

---

## 4. Phase Plans

| Phase | Plan Document | Primary Goal | Key Deliverables |
| :--- | :--- | :--- | :--- |
| **Phase 1** | [phase-1-infra-auth-vertical-slice.md](./phase-1-infra-auth-vertical-slice.md) | Local Infra, Auth & FE–BE Vertical Slice | Docker Compose stack, Keycloak PKCE realm, Spring Security Resource Server + CORS, Angular Quote/Checkout SPA, 401 refresh queue interceptor, CORS & JWT expiry drill |
| **Phase 2** | [phase-2-core-backend-concurrency-db-tuning.md](./phase-2-core-backend-concurrency-db-tuning.md) | Core Backend, Concurrency & Database Tuning | `@Version` optimistic locking + 20-thread contention test, `@Async` `ThreadPoolTaskExecutor` + `CallerRunsPolicy`, 100k-row `EXPLAIN (ANALYZE, BUFFERS)` composite B-Tree tuning, Redis Cache-Aside with stampede protection |
| **Phase 3** | [phase-3-payment-outbox-inbox-rabbitmq-dlq.md](./phase-3-payment-outbox-inbox-rabbitmq-dlq.md) | Payment Flow & Distributed Systems | PostgreSQL `idempotency_keys`, Transactional Outbox (`FOR UPDATE SKIP LOCKED`), RabbitMQ Topic + DLX/DLQ, Idempotent Inbox (`ON CONFLICT DO NOTHING`), flaky gateway + replay, `v1` -> `v2` event versioning |
| **Phase 4** | [phase-4-cqrs-mongodb-angular-dashboard.md](./phase-4-cqrs-mongodb-angular-dashboard.md) | Data Aggregation, Sync & Dashboard Optimization | CQRS projection into MongoDB `policies_view`, polymorphic coverages, compound & multikey indexes, aggregation pipeline, Angular keyset-paginated dashboard, SSE/polling, `OnPush` + Signals + `@for track` |
| **Phase 5** | [phase-5-automated-testing-unit-testcontainers.md](./phase-5-automated-testing-unit-testcontainers.md) | Automated Testing (Unit & Testcontainers) | JUnit 5 + Mockito domain tests, Testcontainers (`PostgreSQLContainer`, `MongoDBContainer`, Redis, `RabbitMQContainer`) via `@ServiceConnection`, E2E async pipeline & contention suites, LocalStack SQS/SNS note |
| **Phase 6** | [phase-6-observability-tracing-ai-workflow.md](./phase-6-observability-tracing-ai-workflow.md) | Observability, Tracing & AI Workflow | OTel + Jaeger + Loki + Grafana, W3C `traceparent` across Angular -> Spring -> Outbox -> RabbitMQ -> Fulfillment, JSON MDC logging, JPA N+1 & MongoDB `COLLSCAN` drills, `ai-review-log.md` |
