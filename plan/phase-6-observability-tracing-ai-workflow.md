# Phase 6: Observability, Tracing & AI Workflow

## 1. Overview & Metadata

* **Goal:** Achieve end-to-end distributed tracing (`traceparent` / `traceId`) across Angular, Spring Boot, PostgreSQL Outbox, RabbitMQ, and MongoDB, correlate structured JSON logs, practice diagnosing N+1 & unindexed query bottlenecks, and document disciplined AI coding review practices.
* **Prerequisites:** Phases 1–5 complete.
* **Estimated Effort:** 1–2 days.
* **Key Interview Topics Covered:** W3C Trace Context (`traceparent`), Micrometer Tracing + OpenTelemetry, async Outbox/AMQP context propagation, structured JSON MDC logging, diagnosing JPA N+1 & MongoDB `COLLSCAN` via traces, AI-assisted engineering & code review rigor.

---

## 2. Architecture & Trace Propagation Flow

```mermaid
flowchart LR
    SPA["Angular SPA<br/>(Generates W3C traceparent)"] -->|HTTP Header: traceparent| ORD["order-policy-service<br/>(Micrometer OTel)"]
    ORD -->|Saves trace_context| OUT[(orders.outbox_events)]
    OUT -->|Poller injects AMQP header| RMQ["RabbitMQ<br/>(insurpay.events.exchange)"]
    RMQ -->|observation-enabled=true| FUL["fulfillment-analytics-service<br/>(Same traceId!)"]
    ORD -->|OTLP :4317| OTEL[OTel Collector]
    FUL -->|OTLP :4317| OTEL
    OTEL --> JAE[Jaeger UI :16686]
    ORD & FUL -->|JSON Logs with traceId/spanId| LOKI[Loki :3100 -> Grafana :3000]
```

---

## 3. Step-by-Step Implementation Plan

### Step 3.1: Observability Stack (`infra/docker-compose.yml` & `infra/observability/`)
Add observability services to `infra/docker-compose.yml` (or a compose profile `observability`):
* **OpenTelemetry Collector (`otel/opentelemetry-collector-contrib`, ports `4317` gRPC, `4318` HTTP):** Receives OTLP spans from both Spring Boot services and exports to Jaeger.
* **Jaeger (`jaegertracing/all-in-one`, UI port `16686`):** Visualizes distributed trace waterfalls.
* **Loki (`grafana/loki`, port `3100`) + Promtail + Grafana (`grafana/grafana`, port `3000`):** Aggregates structured JSON logs searchable by `traceId`.
* *(Alternative documented for R1)*: Datadog Java Agent (`-javaagent:dd-java-agent.jar`) provides drop-in auto-instrumentation for HTTP, JDBC, RabbitMQ, and MongoDB with zero code changes if targeting Datadog APM.

### Step 3.2: End-to-End Trace Propagation
1. **Angular SPA (`request-headers.interceptor.ts`):**
   * Generate W3C `traceparent` header (`00-<32-hex-traceId>-<16-hex-spanId>-01`) if not present, alongside `X-Correlation-Id`.
   * Surface `traceId` in a dev-mode footer/error toast so any failed UI action can be immediately looked up in Jaeger/Grafana.
2. **Spring Boot Services (`order-policy-service` & `fulfillment-analytics-service`):**
   * Dependencies: `spring-boot-starter-actuator`, `micrometer-tracing-bridge-otel`, `opentelemetry-exporter-otlp`.
   * `application.yml`:
     * `management.tracing.sampling.probability: 1.0`
     * `management.otlp.tracing.endpoint: http://localhost:4318/v1/traces`
     * `spring.rabbitmq.template.observation-enabled: true`
     * `spring.rabbitmq.listener.simple.observation-enabled: true`
3. **Outbox Trace Context Handoff:**
   * Because the Outbox Poller runs on a `@Scheduled` thread later, it would normally start a *new* trace.
   * When `CheckoutService` writes `orders.outbox_events`, store the active `traceparent` string (`00-{traceId}-{spanId}-01`) in `outbox_events.trace_context`.
   * In `OutboxPoller`, parse `trace_context` using OpenTelemetry `W3CTraceContextPropagator` (or `Observation` parent context) and inject `traceparent` into the RabbitMQ AMQP message headers via `MessagePostProcessor`.
   * Result: One continuous trace waterfall from Angular click -> `order-policy-service` -> `fulfillment-analytics-service` -> MongoDB.

### Step 3.3: Structured JSON Logging (`logback-spring.xml`)
* Add `net.logstash.logback:logstash-logback-encoder` to both services.
* Configure `logback-spring.xml` with `LogstashEncoder` outputting JSON to stdout with fields:
  * `timestamp`, `level`, `service` (`order-policy-service` / `fulfillment-analytics-service`), `traceId` (`%X{traceId}`), `spanId` (`%X{spanId}`), `correlationId` (`%X{correlationId}`), `logger`, `message`.
* Add a servlet `OncePerRequestFilter` to populate `MDC.put("correlationId", ...)` from `X-Correlation-Id` and clear it in `finally`.

### Step 3.4: AI Coding Tools Workflow (`docs/ai-review-log.md`)
Create `docs/ai-review-log.md` documenting:
* **Where AI Accelerated Delivery:** Docker Compose boilerplate, Angular reactive form + Tailwind/SCSS scaffolding, Testcontainers setup boilerplate.
* **Concrete Bugs Caught During Senior Code Review:**
  1. Missing `@Transactional` or Spring AOP proxy self-invocation (`this.claimPromo(...)` bypassing `@Retryable` / `@Transactional`).
  2. Missing `FOR UPDATE SKIP LOCKED` on Outbox poller query (risk of duplicate event publishing across replicas).
  3. Unindexed `userId` / `issuedAt` in MongoDB `policies_view` and wrong column order in PostgreSQL composite index.
  4. Missing `request_hash` validation on `idempotency_keys` (allowing silent reuse of a key for a different payload).
  5. RxJS subscription leak in Angular dashboard polling (fixed with `takeUntilDestroyed()` and `switchMap`).

---

## 4. Hands-On Drills & Experiments

### Drill 6A: JPA N+1 Query Diagnosis & Fix
1. **Inject Bug:** Add an endpoint `GET /api/v1/orders/with-payments` that fetches 50 `Policy` entities and lazily accesses `policy.getPayments()` inside a loop (`open-in-view: false` or `@Transactional(readOnly = true)`).
2. **Diagnose:** Trigger the endpoint, copy the `traceId` from the response/log, open Jaeger (`http://localhost:16686`), and inspect the trace waterfall showing 1 + 50 sequential JDBC spans.
3. **Fix & Verify:** Replace with `@EntityGraph(attributePaths = "payments")` or `JOIN FETCH` (with pagination handled via IDs/batching), re-run, and verify Jaeger drops from 51 SQL spans to 1–2 spans.

### Drill 6B: Unindexed MongoDB `COLLSCAN` Diagnosis & Fix
1. **Inject Bug:** Temporarily drop `userId_1_status_1_issuedAt_-1__id_-1` in `mongosh` on the 50k-document `policies_view` collection.
2. **Diagnose:** Load the Angular Dashboard, note the slow response, and look up the `traceId` in Jaeger + Grafana/Loki logs to pinpoint the slow MongoDB `find` span (`COLLSCAN` in `explain("executionStats")`).
3. **Fix & Verify:** Recreate the compound index, re-run, and observe the MongoDB span latency drop from tens/hundreds of ms to `< 5ms`.

---

## 5. Verification & Definition of Done (DoD)

- [ ] Jaeger (`http://localhost:16686`) displays a single connected `traceId` spanning Angular -> `order-policy-service` -> RabbitMQ -> `fulfillment-analytics-service` -> MongoDB.
- [ ] Both services emit structured JSON logs containing `traceId`, `spanId`, and `correlationId`.
- [ ] Both N+1 JPA and MongoDB `COLLSCAN` troubleshooting drills are executed and verified in Jaeger.
- [ ] `docs/ai-review-log.md` is populated with concrete scaffolding wins and bugs caught in review.

---

## 6. R1 Interview Talking Points & Pitfalls

* **Why propagate `traceparent` through `outbox_events`?** Without storing `trace_context` in the Outbox row, the `@Scheduled` poller starts a brand-new trace, severing the link between the user's HTTP checkout request and downstream async fulfillment.
* **Pitfall:** Leaving `spring.jpa.open-in-view=true` (Spring Boot default) hides N+1 lazy-loading bugs during dev while holding DB connections open during JSON serialization/view rendering. Explicitly set `open-in-view: false`.
