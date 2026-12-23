# Phase N: [Phase Title] — Implementation Notes

* **Status:** `Completed` | `In Progress`
* **Date Completed:** `YYYY-MM-DD`
* **Build Plan:** [phase-N-....md](../plan/phase-N-....md)
* **R1 Requirements Covered:** *(List matching items from [r1-requirements-map.md](./r1-requirements-map.md))*

---

## 1. Implemented Files Inventory

| Root File Path | Component / Layer | Responsibility & Key Symbols |
| :--- | :--- | :--- |
| `[path/to/file]` | e.g., `order-policy-service` | Brief description of classes, configs, or migrations implemented |

---

## 2. End-to-End Code & Data Flow Walkthrough

Trace the exact runtime call chain from entry point (Angular UI / HTTP / AMQP / Scheduler) through services, locks/caches, and database persistence:

1. **Step 1:** ...
2. **Step 2:** ...
3. **Step 3:** ...

---

## 3. Key Design Decisions & R1 Interview Trade-offs

* **Decision 1:** What was chosen, what alternative was rejected, and why.
* **Cloud / Production Bridge:** How this maps to AWS Cognito / SQS-SNS / Datadog (if applicable).

---

## 4. Drills, Tests & Captured Verification Evidence

### Commands Run
```powershell
# Paste exact verification commands run from project root
```

### Captured Outputs / Observations
* **Tests / Load / `EXPLAIN ANALYZE` / DevTools:** Summarize or paste key lines of verified output.

---

## 5. Self-Check Study Questions

Practice answering these out loud before the R1 screen:
1. *Question 1...*
2. *Question 2...*
3. *Question 3...*
4. *Question 4...*
5. *Question 5...*
