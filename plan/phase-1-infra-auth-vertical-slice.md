# Phase 1: Local Infra, Auth & FE–BE Vertical Slice

## 1. Overview & Metadata

* **Goal:** Establish end-to-end authentication (OAuth2/OIDC with Authorization Code + PKCE) and a working fullstack request flow from Angular (`4200`) through Spring Boot (`8081`) to PostgreSQL (`5432`) from day one.
* **Prerequisites:** Docker Desktop, Java 21, Maven 3.9+, Node.js 20+ / Angular CLI 19+.
* **Estimated Effort:** 1–2 days.
* **Key Interview Topics Covered:** OAuth2 Authorization Code + PKCE (`S256`), JWT validation & Keycloak role mapping, Spring Security `SecurityFilterChain`, CORS preflight (`OPTIONS`), RxJS `BehaviorSubject` 401 token refresh queuing, UUID `Idempotency-Key` & `X-Correlation-Id` propagation.

---

## 2. Architecture & Request Flow

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant SPA as Angular SPA (:4200)
    participant KC as Keycloak (:8080/realms/insurpay)
    participant API as order-policy-service (:8081)

    User->>SPA: Click Login
    SPA->>KC: /auth (response_type=code, code_challenge=S256)
    KC-->>SPA: Redirect with ?code=...
    SPA->>KC: POST /token (code + code_verifier)
    KC-->>SPA: access_token (JWT) + refresh_token
    User->>SPA: Submit Quote / Checkout
    SPA->>API: OPTIONS /api/v1/checkout (CORS preflight)
    API-->>SPA: 200 OK (Allow-Origin, Allow-Headers)
    SPA->>API: POST /api/v1/checkout (Bearer JWT, Idempotency-Key, X-Correlation-Id)
    alt Access Token Expired (401)
        API-->>SPA: 401 Unauthorized
        SPA->>KC: POST /token (grant_type=refresh_token, queued via BehaviorSubject)
        KC-->>SPA: New access_token
        SPA->>API: Retry POST /api/v1/checkout with new Bearer JWT
    end
    API-->>SPA: 200/201 JSON Response
```

---

## 3. Step-by-Step Implementation Plan

### Step 3.1: Docker Compose Stack (`infra/docker-compose.yml`)
Create `infra/docker-compose.yml` and supporting init scripts so all core backing services boot with healthchecks and persistent volumes:
* **`postgres` (`postgres:16-alpine`, port `5432`):** Database `insurpay`, user/password `insurpay`. Mount `infra/postgres/init.sql` to `/docker-entrypoint-initdb.d/init.sql` creating schemas `orders` and `fulfillment`.
* **`mongodb` (`mongo:7`, port `27017`):** Database `insurpay_read`. Mount `infra/mongo/init.js` to `/docker-entrypoint-initdb.d/init.js`.
* **`redis` (`redis:7-alpine`, port `6379`):** Enable `appendonly yes` and healthcheck `redis-cli ping`.
* **`rabbitmq` (`rabbitmq:3-management-alpine`, ports `5672`, `15672`):** Default user/pass `insurpay`/`insurpay`, Management UI on `http://localhost:15672`.
* **`keycloak` (`quay.io/keycloak/keycloak:26.0`, port `8080`):** Start with `start-dev --import-realm`, mounting `infra/keycloak/insurpay-realm.json` to `/opt/keycloak/data/import/insurpay-realm.json`.

### Step 3.2: Keycloak Realm Configuration (`infra/keycloak/insurpay-realm.json`)
* **Realm:** `insurpay`.
* **Public Client:** `insurpay-web`
  * `publicClient: true`, `standardFlowEnabled: true`, `directAccessGrantsEnabled: false`
  * `pkceCodeChallengeMethod: "S256"`
  * `redirectUris: ["http://localhost:4200/*"]`
  * `webOrigins: ["http://localhost:4200"]`
* **Realm Roles:** `CUSTOMER`, `ADMIN`.
* **Test Users:**
  * `customer1` / `customer1` -> role `CUSTOMER`
  * `admin1` / `admin1` -> role `ADMIN`
* **Token Lifespans:** Default `accessTokenLifespan: 300` (5 min) for normal dev; keep easy to lower to `30` seconds for the expiry drill.

### Step 3.3: Spring Boot Resource Server (`services/order-policy-service`)
* **Dependencies (`pom.xml`):** `spring-boot-starter-web`, `spring-boot-starter-security`, `spring-boot-starter-oauth2-resource-server`, `spring-boot-starter-validation`, `spring-boot-starter-data-jpa`, `flyway-core`, `flyway-database-postgresql`, `postgresql`.
* **Configuration (`src/main/resources/application.yml`):**
  * `server.port: 8081`
  * `spring.security.oauth2.resourceserver.jwt.issuer-uri: http://localhost:8080/realms/insurpay`
  * `spring.jpa.properties.hibernate.default_schema: orders`
* **Security & CORS (`config/SecurityConfig.java`):**
  * Stateless `SessionCreationPolicy.STATELESS`, CSRF disabled for pure JWT Bearer API.
  * Explicit `CorsConfigurationSource` bean:
    * `allowedOrigins`: `["http://localhost:4200"]`
    * `allowedMethods`: `["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"]`
    * `allowedHeaders`: `["Authorization", "Content-Type", "Idempotency-Key", "X-Correlation-Id"]`
    * `exposedHeaders`: `["X-Correlation-Id"]`
    * `allowCredentials`: `false` (using Bearer header, not cookies).
  * Custom `JwtAuthenticationConverter` extracting `realm_access.roles` from Keycloak JWT claims and mapping each to `SimpleGrantedAuthority("ROLE_" + role)`.
  * Route rules: `/actuator/health` `permitAll()`, `/api/v1/admin/**` `hasRole("ADMIN")`, `/api/v1/**` `authenticated()`.
* **Vertical Slice Endpoints (`controller/QuoteCheckoutController.java`):**
  * `POST /api/v1/quotes` -> accepts `{ productType, coverageAmount, applicantAge, promoCode? }`, returns `{ quoteId, productType, monthlyPremium, totalPremium, validUntil }`.
  * `POST /api/v1/checkout` -> requires `Idempotency-Key` and `X-Correlation-Id` headers; returns `{ policyId, status: "PENDING", correlationId }` (stubbed persistence in Phase 1, expanded in Phase 3).
  * `GET /api/v1/admin/health` -> returns `200 OK` only for `ADMIN` role.

### Step 3.4: Angular SPA & Interceptors (`frontend/insurpay-web`)
* **Project Setup:** Angular 19+ standalone application (`ng new insurpay-web --standalone --style=scss`), install `angular-oauth2-oidc` (or custom PKCE OIDC service).
* **Auth Service (`src/app/core/auth/auth.service.ts`):**
  * Configure OIDC discovery (`http://localhost:8080/realms/insurpay`), `clientId: 'insurpay-web'`, `responseType: 'code'`, `scope: 'openid profile email'`, `useSilentRefresh: false`.
  * Expose Signals: `isAuthenticated`, `userProfile`, `accessToken`.
* **HTTP Interceptor 1 — Correlation & Idempotency (`src/app/core/interceptors/request-headers.interceptor.ts`):**
  * Attach `X-Correlation-Id: crypto.randomUUID()` to every `/api/` request.
  * Attach `Idempotency-Key: crypto.randomUUID()` on mutating checkout requests (`POST /api/v1/checkout`) if not already present (preserving the same key across 401 retries!).
* **HTTP Interceptor 2 — Auth & 401 Refresh Queue (`src/app/core/interceptors/auth.interceptor.ts`):**
  * Clone outgoing `/api/` requests with `Authorization: Bearer <token>`.
  * On `401 Unauthorized`:
    * Maintain module/service-level `isRefreshing = false` and `refreshTokenSubject = new BehaviorSubject<string | null>(null)`.
    * First failing request sets `isRefreshing = true`, `refreshTokenSubject.next(null)`, calls `authService.refreshToken()`, emits new token to `refreshTokenSubject`, and retries.
    * Concurrent failing requests wait on `refreshTokenSubject.pipe(filter(token => token !== null), take(1), switchMap(token => next(addToken(req, token))))`.
    * On refresh failure, clear tokens and trigger login redirect.
* **Quote & Checkout Feature (`src/app/features/checkout/checkout.component.ts`):**
  * Standalone component with `ChangeDetectionStrategy.OnPush` and reactive form for Health / Auto / Travel selection, quote calculation, and checkout submission.

---

## 4. Hands-On Drills & Experiments

### Drill 1A: CORS Preflight (`OPTIONS`) Failure Diagnosis
1. **Break:** Temporarily remove `"Idempotency-Key"` from `allowedHeaders` in `SecurityConfig.java` (or change `allowedOrigins` to `http://localhost:4201`) and restart `order-policy-service`.
2. **Observe:** Open Chrome DevTools -> Network tab, submit Checkout in Angular. Observe the preflight `OPTIONS /api/v1/checkout` returning `403 Forbidden` (Invalid CORS request) and the browser blocking the subsequent `POST` with a CORS error in Console.
3. **Fix & Verify:** Restore `"Idempotency-Key"` and `http://localhost:4200`, restart, and verify `OPTIONS` returns `200 OK` with `Access-Control-Allow-Headers` containing `Idempotency-Key` and `X-Correlation-Id`.

### Drill 1B: Mid-Session JWT Expiry & Concurrent 401 Refresh Race Condition
1. **Break:** In Keycloak Admin UI (`http://localhost:8080`), set `insurpay` realm **Access Token Lifespan** to `30` seconds.
2. **Trigger:** Log in as `customer1`, wait 35 seconds, then trigger 3 parallel API calls simultaneously from the Angular UI (e.g., `forkJoin` calling `/api/v1/quotes` + two test endpoints).
3. **Observe:** In Chrome DevTools -> Network tab, verify all 3 initial requests return `401`, **only 1** `POST /protocol/openid-connect/token` (`grant_type=refresh_token`) is fired, and all 3 requests automatically retry with the new JWT and succeed (`200 OK`).
4. **Cleanup:** Reset Access Token Lifespan back to `300` seconds.

---

## 5. Verification & Definition of Done (DoD)

- [ ] `docker compose -f infra/docker-compose.yml up -d` brings up Postgres, MongoDB, Redis, RabbitMQ (`15672` accessible), and Keycloak (`8080` accessible with `insurpay` realm imported) all `healthy`.
- [ ] Logging in as `customer1` in Angular (`http://localhost:4200`) completes PKCE flow and retrieves a valid JWT.
- [ ] `POST /api/v1/quotes` and `POST /api/v1/checkout` succeed with `200`/`201` and echo `X-Correlation-Id`.
- [ ] Calling `GET /api/v1/admin/health` as `customer1` returns `403 Forbidden`; as `admin1` returns `200 OK`.
- [ ] Both CORS and 401 refresh-queue drills are executed and verified in Chrome DevTools.

---

## 6. R1 Interview Talking Points & Pitfalls

* **Why PKCE for an Angular SPA?** SPAs are public clients and cannot securely store a `client_secret`. PKCE (`code_verifier` + `S256` `code_challenge`) prevents authorization code interception attacks.
* **Why `BehaviorSubject` for 401 refresh?** Without queuing, 5 concurrent dashboard calls failing with `401` fire 5 simultaneous `refresh_token` requests; with refresh token rotation enabled in Keycloak, the 2nd–5th requests fail with `invalid_grant` and log the user out.
* **Pitfall:** Preserving `Idempotency-Key` across 401 retries—if the header interceptor runs *after* the auth retry and generates a new UUID on retry, idempotency breaks. Generate `Idempotency-Key` at the checkout action/service boundary or guard with `if (!req.headers.has('Idempotency-Key'))`.
