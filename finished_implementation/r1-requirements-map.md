# Discovermarket R1 Requirements Map

This map links every technical expectation of the **Discovermarket R1 Fullstack Screen** (Senior Java / Spring Boot + Angular) to the exact InsurPay build phase, target root code locations, and cloud/production conceptual bridges.

---

## 1. Master Requirement Matrix

| # | R1 Requirement Area | Specific Topics & Skills | InsurPay Phase(s) | Target Root Code Locations | Mastery Status |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **1** | **Fullstack Ownership (BE + FE)** | Independent Angular feature ownership alongside Senior Spring Boot backend architecture (beyond 20–30% FE exposure) | Phases 1, 4, 6 | `frontend/insurpay-web/`, `services/order-policy-service/`, `services/fulfillment-analytics-service/` | `[ ]` Not Started |
| **2** | **FE Fundamentals** | Modern TypeScript/JavaScript, Angular 19+ Standalone Components, Signals (`signal`, `computed`, `toSignal`), RxJS, `ChangeDetectionStrategy.OnPush`, `@for (...; track ...)` | Phases 1, 4 | `frontend/insurpay-web/src/app/features/checkout/`, `frontend/insurpay-web/src/app/features/dashboard/` | `[ ]` Not Started |
| **3** | **FE–BE Integration** | REST API calls, reactive data flow, functional HTTP interceptors, `Idempotency-Key` & `X-Correlation-Id`, CORS preflight (`OPTIONS`), 401 refresh queuing (`BehaviorSubject`), Chrome DevTools debugging | Phases 1, 4, 6 | `frontend/insurpay-web/src/app/core/interceptors/`, `services/order-policy-service/.../SecurityConfig.java` | `[~]` Phase 1 Done |
| **4** | **System Design** | Microservices boundaries, polyglot persistence (Postgres write + MongoDB read), payment checkout flow, CQRS data aggregation & async synchronization | Phases 1, 3, 4 | `services/order-policy-service/`, `services/fulfillment-analytics-service/` | `[ ]` Not Started |
| **5** | **Backend & Auth** | Spring Boot 3, custom `@Async` `ThreadPoolTaskExecutor` + `CallerRunsPolicy`, concurrency & `@Version` optimistic locking + `@Retryable`, REST API design, OAuth2/OIDC JWT validation & SSO (Keycloak / AWS Cognito) | Phases 1, 2 | `infra/keycloak/insurpay-realm.json`, `services/order-policy-service/.../config/`, `.../PromoQuotaService.java` | `[~]` Phase 1 Done |
| **6** | **Distributed Systems** | PostgreSQL `idempotency_keys` (`request_hash` + cached response), Transactional Outbox (`FOR UPDATE SKIP LOCKED`), Idempotent Inbox (`ON CONFLICT DO NOTHING`), RabbitMQ `TopicExchange` + `DLX`/`DLQ` & replay, backward-compatible event versioning (`v1` -> `v2`) | Phase 3 | `services/order-policy-service/.../OutboxPoller.java`, `services/fulfillment-analytics-service/.../PaymentEventListener.java` | `[ ]` Not Started |
| **7** | **Database & Performance** | PostgreSQL composite B-Tree indexing (`EXPLAIN (ANALYZE, BUFFERS)`), Redis Cache-Aside & stampede protection, MongoDB polymorphic documents, compound & multikey indexes, aggregation pipelines, keyset pagination, JPA N+1 & MongoDB `COLLSCAN` troubleshooting | Phases 2, 4, 6 | `services/*/src/main/resources/db/migration/`, `scripts/seed-policies.sql`, `docs/sql-tuning-results.md`, `.../PolicyDashboardRepository.java` | `[ ]` Not Started |
| **8** | **Testing** | Unit tests (JUnit 5 + Mockito + AssertJ), Integration tests (Testcontainers `@ServiceConnection` for Postgres, MongoDB, Redis, RabbitMQ) + Awaitility + LocalStack (SQS/SNS) parity | Phase 5 | `services/*/src/test/java/` | `[ ]` Not Started |
| **9** | **Monitoring, DevOps & AI Workflow** | Docker Compose, structured JSON logging (MDC `traceId`/`spanId`), distributed tracing (`traceparent` FE -> BE -> Outbox -> AMQP -> Fulfillment) with OTel/Jaeger/Loki/Grafana (and Datadog APM parity), AI coding workflow & review bug log | Phases 1, 6 | `infra/docker-compose.yml`, `infra/observability/`, `.../logback-spring.xml`, `docs/ai-review-log.md` | `[ ]` Not Started |

---

## 2. Cloud & Production Conceptual Bridges (R1 Interview Talking Points)

### A. Keycloak (Local) <-> AWS Cognito (Cloud)
* **Same OIDC/OAuth2 Contract:** Both issue standard RS256-signed JWTs and expose a `.well-known/openid-configuration` discovery endpoint + JWKS public keys.
* **Angular SPA:** Uses Authorization Code + PKCE (`S256`) identically against either Keycloak (`/realms/insurpay/protocol/openid-connect/auth`) or a Cognito User Pool Hosted UI.
* **Spring Boot Resource Server:** Only `spring.security.oauth2.resourceserver.jwt.issuer-uri` changes (`https://cognito-idp.<region>.amazonaws.com/<userPoolId>`). Role extraction switches from Keycloak `realm_access.roles` to Cognito's `cognito:groups` claim inside the same `JwtAuthenticationConverter` pattern.

### B. RabbitMQContainer (Local) <-> LocalStack AWS SQS/SNS (Cloud)
* **Same Testcontainers Pattern:** Phase 5 uses `RabbitMQContainer` with `@ServiceConnection` to verify real broker delivery, retries, and DLQ routing.
* **Cloud Parity:** When targeting AWS SNS/SQS, swap `RabbitMQContainer` for `LocalStackContainer` (`org.testcontainers:localstack`) with `Service.SQS` and `Service.SNS`, provision topics/queues/redrive policies in `@BeforeAll`, and wire the endpoint via `@DynamicPropertySource`. The Outbox -> Broker -> Idempotent Inbox -> DLQ architecture remains identical.

### C. OpenTelemetry + Jaeger/Loki (Local) <-> Datadog APM (Cloud)
* **Same W3C `traceparent` & MDC Propagation:** Phase 6 propagates `traceparent` from Angular -> Spring Boot -> `outbox_events.trace_context` -> RabbitMQ AMQP headers -> Fulfillment Service, and logs `traceId`/`spanId` in JSON via `logback-spring.xml`.
* **Datadog Parity:** In production, attaching `-javaagent:dd-java-agent.jar` (or exporting OTLP directly to the Datadog Agent) captures the exact same HTTP, JDBC, RabbitMQ, and MongoDB spans and correlates logs by `dd.trace_id` / `dd.span_id`.
