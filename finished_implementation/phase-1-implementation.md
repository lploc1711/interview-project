# Phase 1: Local Infra, Auth & FE–BE Vertical Slice — Implementation Notes

* **Status:** `Completed` (Code & build/test verification complete; live Docker runtime drills ready to execute locally)
* **Date Completed:** `2026-12-23`
* **Build Plan:** [phase-1-infra-auth-vertical-slice.md](../plan/phase-1-infra-auth-vertical-slice.md)
* **R1 Requirements Covered:** Fullstack Ownership (BE + FE), FE Fundamentals (Angular 19 Standalone + Signals + `OnPush`), FE–BE Integration (CORS, functional interceptors, 401 refresh queue, UUID headers), Backend & Auth (Spring Boot 3.4 Resource Server, OAuth2/OIDC PKCE, Keycloak RBAC)

---

## 1. Implemented Files Inventory

| Root File Path | Component / Layer | Responsibility & Key Symbols |
| :--- | :--- | :--- |
| [docker-compose.yml](../infra/docker-compose.yml) | Infrastructure | Spins up PostgreSQL (`5432`), MongoDB (`27017`), Redis (`6379`), RabbitMQ (`5672`/`15672`), and Keycloak (`8080`) with healthchecks on `insurpay-net` |
| [init.sql](../infra/postgres/init.sql) | PostgreSQL | Creates isolated `orders` and `fulfillment` schemas |
| [init.js](../infra/mongo/init.js) | MongoDB | Initializes `insurpay_read.policies_view` and compound index `idx_policies_user_status_issued_id` |
| [insurpay-realm.json](../infra/keycloak/insurpay-realm.json) | Keycloak | Realm `insurpay`, public PKCE (`S256`) client `insurpay-web`, `CUSTOMER`/`ADMIN` roles, `realm_access.roles` mapper, users `customer1` & `admin1` |
| [pom.xml](../services/order-policy-service/pom.xml) | `order-policy-service` | Spring Boot `3.4.3`, Java 21, Web, Security, OAuth2 Resource Server, JPA, Flyway, Postgres, Actuator |
| [application.yml](../services/order-policy-service/src/main/resources/application.yml) | `order-policy-service` | Port `8081`, `open-in-view: false`, `orders` schema, Keycloak `issuer-uri`, CORS allowed origins |
| [V1__init_quotes_table.sql](../services/order-policy-service/src/main/resources/db/migration/V1__init_quotes_table.sql) | `order-policy-service` | Flyway baseline migration creating `orders.quotes` |
| [SecurityConfig.java](../services/order-policy-service/src/main/java/com/insurpay/order/config/SecurityConfig.java) | `order-policy-service` | Stateless `SecurityFilterChain`, `CorsConfigurationSource`, `KeycloakRealmRoleConverter` (`ROLE_*`), RBAC route rules |
| [CorrelationIdFilter.java](../services/order-policy-service/src/main/java/com/insurpay/order/config/CorrelationIdFilter.java) | `order-policy-service` | `OncePerRequestFilter` (`HIGHEST_PRECEDENCE`) extracting/generating `X-Correlation-Id`, populating `MDC`, and echoing response header |
| [QuotePricingService.java](../services/order-policy-service/src/main/java/com/insurpay/order/service/QuotePricingService.java) | `order-policy-service` | Calculates monthly & annual premiums for `HEALTH`, `AUTO`, `TRAVEL` with age brackets and `DISCOVER20` promo |
| [QuoteCheckoutController.java](../services/order-policy-service/src/main/java/com/insurpay/order/controller/QuoteCheckoutController.java) | `order-policy-service` | `POST /api/v1/quotes`, `POST /api/v1/checkout` (`Idempotency-Key` required, returns `202 Accepted`), `GET /api/v1/me` |
| [AdminHealthController.java](../services/order-policy-service/src/main/java/com/insurpay/order/controller/AdminHealthController.java) | `order-policy-service` | `GET /api/v1/admin/health` gated by `@PreAuthorize("hasRole('ADMIN')")` |
| [GlobalExceptionHandler.java](../services/order-policy-service/src/main/java/com/insurpay/order/controller/GlobalExceptionHandler.java) | `order-policy-service` | Uniform `ApiErrorResponse` with `correlationId` for validation, missing headers, and `AccessDeniedException` |
| [QuoteCheckoutControllerTest.java](../services/order-policy-service/src/test/java/com/insurpay/order/controller/QuoteCheckoutControllerTest.java) | `order-policy-service` | 6 `@WebMvcTest` cases covering 401, quote + correlation echo, missing `Idempotency-Key` 400, 202 checkout, `ADMIN` RBAC, and CORS preflight `OPTIONS` |
| [auth.service.ts](../frontend/insurpay-web/src/app/core/auth/auth.service.ts) | `insurpay-web` | Web Crypto PKCE (`S256`) login, code exchange, `refreshToken()`, JWT claim decoding, and Signals (`accessToken`, `userProfile`, `isAuthenticated`) |
| [request-headers.interceptor.ts](../frontend/insurpay-web/src/app/core/interceptors/request-headers.interceptor.ts) | `insurpay-web` | Attaches `X-Correlation-Id` (every API call) and `Idempotency-Key` (`POST /api/v1/checkout` only if absent) |
| [auth.interceptor.ts](../frontend/insurpay-web/src/app/core/interceptors/auth.interceptor.ts) | `insurpay-web` | Attaches `Bearer` JWT and queues concurrent `401` requests using `isRefreshing` + `BehaviorSubject<string \| null>` |
| [checkout.component.ts](../frontend/insurpay-web/src/app/features/checkout/checkout.component.ts) | `insurpay-web` | `OnPush` + Signals + Reactive Form for Quote, Checkout, Admin RBAC check, and 3-call parallel refresh drill |
| [app.config.ts](../frontend/insurpay-web/src/app/app.config.ts) | `insurpay-web` | Registers `[requestHeadersInterceptor, authInterceptor]` in exact order |

---

## 2. End-to-End Code & Data Flow Walkthrough

1. **PKCE Login (`auth.service.ts`):** Clicking **Sign In with Keycloak (PKCE)** generates a 64-char `code_verifier`, hashes it with Web Crypto `SHA-256` (`S256` `code_challenge`), stores the verifier in `sessionStorage`, and redirects to Keycloak. On `/callback`, `AuthCallbackComponent` exchanges `code` + `code_verifier` for `access_token` and `refresh_token`.
2. **Interceptor Ordering (`app.config.ts`):** Every `/api/` request passes through `requestHeadersInterceptor` *first*, then `authInterceptor`:
   * `requestHeadersInterceptor` sets `X-Correlation-Id` and (for `POST /api/v1/checkout`) `Idempotency-Key` **only if not already present**, so a 401 retry preserves the exact same `Idempotency-Key`.
   * `authInterceptor` attaches `Authorization: Bearer <accessToken>`.
3. **Concurrent 401 Refresh Queue (`auth.interceptor.ts`):** If multiple parallel requests fail with `401`, the first sets `isRefreshing = true`, emits `null` on `refreshTokenSubject`, calls `authService.refreshToken()`, emits the new token, and retries. Concurrent failing requests wait on `refreshTokenSubject.pipe(filter(t => t !== null), take(1), switchMap(...))`, preventing refresh-token rotation storms.
4. **Spring Security & CORS (`SecurityConfig.java` & `CorrelationIdFilter.java`):**
   * `CorrelationIdFilter` (`Ordered.HIGHEST_PRECEDENCE`) runs before Spring Security, populating `MDC("correlationId")` and echoing `X-Correlation-Id` on every response (including errors).
   * `CorsConfigurationSource` permits `http://localhost:4200` and custom headers (`Idempotency-Key`, `X-Correlation-Id`, `Authorization`).
   * `KeycloakRealmRoleConverter` maps `realm_access.roles` to `ROLE_CUSTOMER` / `ROLE_ADMIN`.

---

## 3. Key Design Decisions & R1 Interview Trade-offs

* **Why Web Crypto PKCE directly in `AuthService`?** Zero third-party auth wrapper magic—every step of PKCE (`code_verifier`, `S256` challenge, `/token` exchange, `refresh_token` rotation) is visible in 150 lines of TypeScript.
* **Cloud Bridge (Keycloak ↔ AWS Cognito):** Switching to AWS Cognito requires changing `issuer-uri` to `https://cognito-idp.<region>.amazonaws.com/<userPoolId>` and reading `cognito:groups` instead of `realm_access.roles` in `KeycloakRealmRoleConverter`. The Angular PKCE flow and Spring Security `SecurityFilterChain` remain identical.
* **Why `open-in-view: false`?** Prevents Spring from holding a JDBC connection open during JSON serialization and surfaces lazy-loading N+1 bugs early.

---

## 4. Drills, Tests & Captured Verification Evidence

### Commands Run
```powershell
docker-compose -f infra/docker-compose.yml config -q
mvn -f services/order-policy-service/pom.xml test
npm.cmd --prefix frontend/insurpay-web install
npm.cmd --prefix frontend/insurpay-web run build
```

### Captured Outputs
* **Docker Compose Config:** `compose_exit=0`.
* **Maven `@WebMvcTest` (`QuoteCheckoutControllerTest`):**
  `Tests run: 6, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`).
* **Angular Production Build (`ng build`):**
  `Application bundle generation complete. Initial total: 305.79 kB (82.56 kB transfer)` — zero TypeScript or template errors.

### Live Debugging Drills (Run with Stack Started)
1. **Start stack:** `docker-compose -f infra/docker-compose.yml up -d`, `mvn -f services/order-policy-service/pom.xml spring-boot:run`, `npm.cmd --prefix frontend/insurpay-web start`.
2. **Drill 1A (CORS):** Remove `"Idempotency-Key"` from `SecurityConfig.corsConfigurationSource()`, submit Checkout, and observe `OPTIONS` preflight `403` in Chrome DevTools Network tab. Restore to fix.
3. **Drill 1B (401 Refresh Queue):** Set Keycloak `insurpay` Access Token Lifespan to `30s`, wait 35s after login, click **Fire 3 Parallel Calls (401 Refresh Queue Drill)**, and verify 3 `401` responses trigger **exactly 1** `/token` refresh followed by 3 `200 OK` retries.

---

## 5. Self-Check Study Questions

1. Why must an Angular SPA use Authorization Code + PKCE (`S256`) instead of storing a `client_secret` or using Implicit Flow?
2. Why does `requestHeadersInterceptor` run *before* `authInterceptor` and check `!headers.has('Idempotency-Key')`?
3. Explain step by step how `isRefreshing` + `BehaviorSubject` prevents a token refresh storm when 3 requests return `401` simultaneously.
4. Why does a browser send an `OPTIONS` preflight request before `POST /api/v1/checkout`, and which headers trigger it?
5. How does `KeycloakRealmRoleConverter` bridge Keycloak JWT claims to Spring Security `@PreAuthorize("hasRole('ADMIN')")`?
6. What changes in `SecurityConfig` and `AuthService` if you migrate from Keycloak to AWS Cognito?
