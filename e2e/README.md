# InsurPay E2E Concurrency & Issue Simulation Scripts

Node.js + Axios scripts that hit the live Spring Boot backend (`http://localhost:8081`) with real concurrent HTTP requests (authenticated via Keycloak `http://localhost:8080`).

## Setup
```powershell
npm.cmd --prefix e2e install
```

## Run Simulations

### 1. Promo Quota Race Condition (20 real concurrent HTTP requests vs 5 quotas)
```powershell
npm.cmd --prefix e2e run promo-race
```
Optional env overrides:
```powershell
$env:INITIAL_QUOTA="5"; $env:CONCURRENT_USERS="20"; npm.cmd --prefix e2e run promo-race
```

### 2. Other Phase 2 Issues (PDF Burst, SQL `EXPLAIN ANALYZE`, 15-Request Catalog Stampede)
```powershell
npm.cmd --prefix e2e run all-phase2
```

### 3. Phase 3A Distributed Systems Issues (Double Charge, Dual-Write Loss, Duplicate Inbox, No DLQ, v2 Crash)
```powershell
npm.cmd --prefix e2e run phase3-issues
```

## Structure
```text
e2e/
├── package.json
└── src/
    ├── utils/
    │   └── auth.js
    ├── phase2/
    │   ├── simulate-promo-race.js
    │   └── simulate-all-phase2-issues.js
    └── phase3/
        └── simulate-phase3-issues.js
```

## How Auth Works
`src/utils/auth.js` obtains a real Keycloak JWT for `customer1 / customer1` via the `insurpay-e2e` client (automatically registering `insurpay-e2e` in Keycloak if your container was started before it was added to `insurpay-realm.json`). You can also pass `ACCESS_TOKEN` explicitly to skip login.
