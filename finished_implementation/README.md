# InsurPay — Finished Implementation & R1 Study Hub

> **Repository Convention:** All runnable application code, infrastructure, scripts, and tests are built in the **project root** (`infra/`, `services/`, `frontend/`, `scripts/`, `docs/`).  
> This `finished_implementation/` folder is your **study and verification hub**: after each phase is built and verified in the root folder, its implemented files, end-to-end call flows, design trade-offs, and captured test/drill evidence are documented here for Discovermarket R1 interview preparation.

---

## Quick Links

* **R1 Requirement-to-Code Map:** [r1-requirements-map.md](./r1-requirements-map.md)
* **Phase Documentation Template:** [TEMPLATE.md](./TEMPLATE.md)
* **Build Plans Index:** [../plan/README.md](../plan/README.md)

---

## Phase Implementation Progress

| Phase | Build Plan | Implementation Doc (Planned) | Target Root Folders | Status |
| :--- | :--- | :--- | :--- | :--- |
| **Phase 1** | [phase-1-infra-auth-vertical-slice.md](../plan/phase-1-infra-auth-vertical-slice.md) | [phase-1-implementation.md](./phase-1-implementation.md) | `infra/`, `services/order-policy-service/`, `frontend/insurpay-web/` | `Completed` |
| **Phase 2** | [phase-2-core-backend-concurrency-db-tuning.md](../plan/phase-2-core-backend-concurrency-db-tuning.md) | [phase-2-implementation.md](./phase-2-implementation.md) | `services/order-policy-service/`, `scripts/`, `e2e/`, `docs/` | `Completed` |
| **Phase 3** | [phase-3-payment-outbox-inbox-rabbitmq-dlq.md](../plan/phase-3-payment-outbox-inbox-rabbitmq-dlq.md) | [phase-3-implementation.md](./phase-3-implementation.md) | `services/order-policy-service/`, `services/fulfillment-analytics-service/`, `e2e/` | `Completed` |
| **Phase 4** | [phase-4-cqrs-mongodb-angular-dashboard.md](../plan/phase-4-cqrs-mongodb-angular-dashboard.md) | `phase-4-implementation.md` | `services/fulfillment-analytics-service/`, `frontend/insurpay-web/`, `scripts/` | `Not Started` |
| **Phase 5** | [phase-5-automated-testing-unit-testcontainers.md](../plan/phase-5-automated-testing-unit-testcontainers.md) | `phase-5-implementation.md` | `services/order-policy-service/src/test/`, `services/fulfillment-analytics-service/src/test/` | `Not Started` |
| **Phase 6** | [phase-6-observability-tracing-ai-workflow.md](../plan/phase-6-observability-tracing-ai-workflow.md) | `phase-6-implementation.md` | `infra/`, `services/*/src/main/`, `frontend/insurpay-web/`, `docs/ai-review-log.md` | `Not Started` |

---

## Documentation Workflow (Per Phase)

1. **Build in Root:** Implement the phase inside the root folders following the corresponding plan in `../plan/`.
2. **Verify & Run Drills:** Execute all Definition of Done checks, automated tests, `EXPLAIN ANALYZE` captures, and failure/debugging drills.
3. **Document Here:** Copy [TEMPLATE.md](./TEMPLATE.md) to `phase-N-implementation.md`, linking the exact root files, tracing the runtime flow, and recording real command/test outputs.
4. **Update Status:** Mark the phase `Completed` in this table and check off the corresponding items in [r1-requirements-map.md](./r1-requirements-map.md).
