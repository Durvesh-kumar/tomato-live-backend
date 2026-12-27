# 🍅 Tomato Live — Dispatch & Live Tracking Backend

A Spring Boot backend for food-delivery operations: JWT/OTP authentication, orders and payments, event-driven rider dispatch over Redis GEO, live GPS streaming with Server-Sent Events (SSE), and an order-support assistant grounded in real order data.

**Java 21 · Spring Boot 4.1.4 · PostgreSQL 16 · Redis/Valkey · Apache Kafka 3.8 · Spring Security + JJWT · LangChain4j + Gemini · Docker · GitHub Actions · Railway**

> **Project status:** portfolio project under active development. This README is based on static review of the source. Behavior that differs from the intended design is marked ⚠️ and listed in [Known caveats & roadmap](#known-caveats--roadmap).

## Highlights

- **Concurrency-safe assignment:** a Redis `SETNX` lock plus a conditional SQL update (`WHERE rider_id IS NULL`).
- **Event-driven flow:** Kafka decouples notifications, payments, dispatch and location fan-out.
- **Webhook hardening:** HMAC-SHA256, 5-minute timestamp window, replay detection, after-commit event publish.
- **Token lifecycle:** refresh rotation, blacklist, and `tokenVersion` for logout-all.
- **Extensible design:** Strategy (login, email, payment gateway) and Prototype (email layout).

## Contents

1. [Architecture](#architecture)
2. [Authentication & filter chain](#authentication--filter-chain)
3. [End-to-end flow](#end-to-end-flow)
4. [API reference](#api-reference)
5. [Design patterns](#design-patterns)
6. [Redis/Valkey keyspace](#redisvalkey-keyspace--ttls)
7. [Kafka topics](#kafka-topics)
8. [Run locally](#run-locally)
9. [Docker & deployment](#docker--deployment)
10. [Environment variables](#environment-variables)
11. [Troubleshooting](#troubleshooting)
12. [Known caveats & roadmap](#known-caveats--roadmap)

---

## Architecture

```mermaid
flowchart LR
    C["Clients: customer, restaurant, rider, admin"] --> F["Servlet and Security filters"]
    W["Payment gateway (mock)"] --> F
    F --> API["REST controllers"]
    API --> S["Services: auth, order, payment, dispatch, location, support"]
    S --> PG[("PostgreSQL")]
    S --> R[("Redis / Valkey: cache, locks, GEO, sessions")]
    S --> K{{"Kafka"}}
    K --> N["Notification consumer"] --> SMTP["SMTP"]
    K --> P["Payment consumer"] --> S
    K --> D["Dispatch consumer"] --> S
    K --> L["Location consumer"] --> SSE["SSE emitters"] --> C
    S --> G["Gemini (optional)"]
```

---

## Authentication & filter chain

```mermaid
flowchart TD
    A["HTTP request"] --> T["RequestTrackerFilter: X-Request-Id"]
    T --> J{"Bearer token and path not eval, webhook or actuator?"}
    J -- No --> Z
    J -- Yes --> B{"Blacklisted in Redis?"}
    B -- Yes --> Z
    B -- No --> E{"Signature valid and not expired?"}
    E -- No --> Z
    E -- Yes --> V{"tokenVersion matches Redis, else DB?"}
    V -- No --> Z
    V -- Yes --> U["Load user, set SecurityContext"]
    U --> Z{"Route public or authenticated?"}
    Z -- No --> X["403"]
    Z -- Yes --> RL["RateLimitFilter: 1000 per 60 s"]
    RL --> M["PreAuthorize role check, then controller"]
```

**Public routes:** `/api/auth/**`, `/api/eval/**`, `/api/payments/webhook`, `/v3/api-docs/**`, `/swagger-ui.html`, `/swagger-ui/**`, `/docs`, `/actuator/health`.

| Topic | Behavior |
|---|---|
| Access token | Claims `id`, `role`, `tokenVersion`, `type`. Default lifetime 15 min |
| Refresh token | Default 7 days. Stored per user in Redis, so **one active refresh session per user** |
| Rotation | `/api/auth/refresh` issues a new pair and replaces the stored refresh token |
| Logout | Blacklists the supplied refresh token and evicts the session |
| Logout-all | Also increments `tokenVersion`, which invalidates access tokens |
| Rate limit key | Last 16 characters of the bearer token, else first `X-Forwarded-For` IP, else remote address |
| Redis outage | Rate limiter fails **open**. JWT authentication fails **closed** (403) |

---

## End-to-end flow

```mermaid
sequenceDiagram
    autonumber
    actor Cu as Customer
    participant API
    participant DB as PostgreSQL
    participant K as Kafka
    participant R as Redis
    actor Ri as Rider
    Cu->>API: POST /api/orders
    API->>DB: save order PLACED
    Cu->>API: POST /api/payments/initiate
    API->>DB: save payment PENDING
    Note over API: Gateway calls POST /api/payments/webhook (HMAC)
    API->>DB: payment SUCCESS
    API-->>K: payment-events (after commit)
    K->>API: PaymentEventConsumer
    API->>DB: PLACED to ACCEPTED
    Note over API,DB: Restaurant marks READY
    API->>K: order-ready-dispatch
    K->>API: DispatchKafkaConsumer
    API->>R: GEO search within 5 km
    API->>DB: create 30 s offer for nearest eligible rider
    Ri->>API: POST accept
    API->>R: lock order, increment capacity
    API->>DB: assign rider, READY to PICKED_UP
    Ri->>API: POST location
    API->>K: rider-location-updates
    K->>API: LocationEventConsumer
    API-->>Cu: SSE location-update
    Ri->>API: POST status DELIVERED
    Cu->>API: POST /api/support/ask
```

### Order states

`PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED`, with `CANCELLED` allowed from `PLACED` or `ACCEPTED`.

1. **Order:** saved as `PLACED`. An optional `Idempotency-Key` returns the original order on replay.
2. **Payment:** initiation creates a `PENDING` record through `PaymentGatewayStrategy`.
3. **Webhook:** verifies the signature, deduplicates by event ID, updates the payment, then publishes to Kafka **after commit**.
4. **Acceptance:** a successful payment moves the order to `ACCEPTED` automatically. Manual `ACCEPTED` also requires a successful payment.
5. **Ready:** the restaurant (or admin/manager) sets `READY`, which publishes `OrderReadyEvent`. ⚠️ This publish happens inside the DB transaction, not after commit.
6. **Dispatch:** online riders within 5 km are sorted by distance. The first with free capacity (max 2) gets one 30-second offer. ⚠️ Nothing re-offers the order if it expires or no rider is found.
7. **Pickup:** accepting an offer assigns the rider and moves the order **directly to `PICKED_UP`**.
8. **Tracking:** rider pings are cached, published to Kafka and pushed over SSE. ⚠️ See caveat 1: this path currently fails at JSON serialization.
9. **Delivery:** the assigned rider sets `DELIVERED`.
10. **Support:** status, delay reason and ETA are computed from the database. Gemini writes the answer using a tool call, with a rule-based fallback.

### First-Accept-Wins dispatch

```mermaid
sequenceDiagram
    participant A as Rider A
    participant B as Rider B
    participant API as DispatchService
    participant R as Redis
    participant DB as PostgreSQL
    A->>API: accept offer
    B->>API: accept offer for same order
    API->>R: SET NX order lock for A (15 s)
    R-->>API: OK
    API->>R: SET NX order lock for B
    R-->>API: refused
    API-->>B: 409 ORDER_LOCKED
    API->>R: INCR active_orders for A
    API->>DB: UPDATE where status READY and rider_id is null
    DB-->>API: 1 row
    API->>DB: offer ACCEPTED, other offers EXPIRED
    API->>R: release lock
    API-->>A: 200 assigned
```

The database update is the final guarantee: a late request updates 0 rows and gets `409 ORDER_ALREADY_ASSIGNED`. Automatic dispatch issues one offer per order, so competing offers arise only if more are created for that order.

### Live location fan-out (SSE)

```mermaid
flowchart LR
    R1["POST /api/riders/id/location"] --> GEO[("Redis GEO and online key")]
    R1 --> LS["LocationService, for PICKED_UP orders"]
    R2["POST /api/admin/riders/id/location"] --> LS
    LS --> CA[("Last location cache, 5 min")]
    LS --> K{{"rider-location-updates, key = orderId"}}
    K --> CO["LocationEventConsumer"]
    CO --> E["In-memory emitters by orderId"]
    E --> C1["Customer"]
    E --> C2["Admin"]
    CA -. "replayed on connect" .-> E
```

---

## API reference

### Conventions

**Headers:** `Authorization: Bearer <accessToken>` on protected routes, `Content-Type: application/json` on bodies, optional `X-Request-Id` (echoed back).

**Success wrapper `GlobalApiResponse<T>`** (shown as `GAR<T>`):

```json
{ "success": true, "status": 200, "message": "...", "data": {}, "trackerId": "REQ-a1b2c3d4", "timestamp": "..." }
```

**Error wrapper `ApiErrorResponse`:**

```json
{ "timestamp": "...", "status": 400, "error": "Bad Request", "code": "VALIDATION_FAILED",
  "message": "...", "path": "/api/orders", "validationErrors": {}, "trackerId": "REQ-a1b2c3d4" }
```

**Common statuses:** `400` validation; `403` missing or invalid JWT (no JSON body) or wrong role (`ACCESS_DENIED`); `429` rate limit (⚠️ caveat 1); `500` for unhandled cases, including malformed JSON, invalid enum or UUID.

Swagger UI: `/swagger-ui.html`; OpenAPI: `/v3/api-docs`.

### Authentication — public

| Method & URL | Headers / body | Success | Errors | Side effects |
|---|---|---|---|---|
| `POST /api/auth/register` | `name`, `identifier` (email or Indian mobile), `authProvider`, `role`, `password` | 201 `GAR<RegisterResponse>` | 400, 403, 409 | DB: user `INACTIVE`. Redis: OTP, cooldown, counter. Kafka: notification |
| `POST /api/auth/send-otp` | `identifier`, `purpose` (`LOGIN`, `REGISTRATION`, `PASSWORD_RESET`, `ORDER_DELIVERY`) | 200 `GAR<RegisterResponse>` | 400, 403, 409 | Redis OTP keys. Kafka: notification |
| `POST /api/auth/login` | `loginType` (`PASSWORD` or `OTP`), `identifier`, `secret`; optional `X-Device-Info` | 200 `GAR<LoginResponse>` | 400, 403, 409 (wrong password or type) | Redis: refresh token, device, version. OTP login activates the user |
| `POST /api/auth/refresh` | `X-Refresh-Token` | 200 `GAR<RefreshTokenResponse>` | 400 missing, 401 revoked, 500 expired or malformed | Rotates stored refresh token |
| `POST /api/auth/logout` | `X-Refresh-Token` | 200 `GAR<Void>` | 401 missing, 500 invalid | Redis: blacklist, evict session |
| `POST /api/auth/logout-all` | `X-Refresh-Token` | 200 `GAR<Void>` | 400, 401, 500 | DB: `tokenVersion + 1`. Redis: blacklist, evict |

OTP rules: 6 digits, 5-minute TTL, 60-second cooldown, 5 sends per 15 minutes, 5 verify attempts.

`LoginResponse`: `id, name, email, phone, role, accessToken, refreshToken, tokenType`.

### Orders — `/api/orders`

| Method & URL | Roles | Headers / body | Success | Errors | Side effects |
|---|---|---|---|---|---|
| `POST /api/orders` | CUSTOMER | Optional `Idempotency-Key`; `CreateOrderRequest` | 201 `GAR<OrderResponse>` | 400, 403 | DB insert; evicts customer list |
| `GET /api/orders/{orderId}` | CUSTOMER, RESTAURANT, RIDER, ADMIN, MANAGER | — | 200 `GAR<OrderResponse>` | 403, 404 | Cache `orders` 30 min ⚠️ |
| `GET /api/orders/my-orders` | CUSTOMER | — | 200 `GAR<List<OrderResponse>>` | 403 | Cache 10 min |
| `GET /api/orders/rider/my-orders` | RIDER | — | 200 `GAR<List<OrderResponse>>` | 403 | Cache 5 min |
| `GET /api/orders/{orderId}/status` | All five | — | 200 `GAR<{id,status}>` | 403, 404 | Cache 30 s ⚠️ |
| `POST /api/orders/{orderId}/status` | All five (rules below) | `{ "status": "READY" }` | 200 `GAR<OrderResponse>` | 403, 404, 409 | DB update, cache eviction; `READY` publishes to Kafka |
| `DELETE /api/orders/{orderId}` | CUSTOMER (owner), ADMIN, MANAGER | — | 200 `GAR<OrderResponse>` | 403, 404, 409 | DB `CANCELLED`, cache eviction |

**Status rules:** RESTAURANT sets `ACCEPTED`/`READY`; RIDER sets `PICKED_UP`/`DELIVERED`; CUSTOMER sets `CANCELLED`; ADMIN and MANAGER may make any legal transition. `409` codes: `INVALID_TRANSITION`, `PAYMENT_REQUIRED`.

```json
{ "restaurantId": "<uuid>", "totalAmount": 599.00,
  "restaurantLat": 28.61, "restaurantLng": 77.21,
  "deliveryLat": 28.63, "deliveryLng": 77.22, "deliveryAddress": "..." }
```

`OrderResponse`: `id, customerId, riderId, restaurantId, restaurantLat, restaurantLng, deliveryLat, deliveryLng, total, status, createdAt, updatedAt`.

### Payments — `/api/payments`

| Method & URL | Roles | Headers / body | Success | Errors | Side effects |
|---|---|---|---|---|---|
| `POST /initiate` | CUSTOMER | `order_id`, `amount` (≥ 1.00), `currency` (default INR), `provider`, `idempotency_key` | 200 `GAR<PaymentResponse>` | 400, 409 `PAYMENT_IN_PROGRESS` | Redis lock 15 s; DB `PENDING` |
| `GET /orders/{orderId}` | CUSTOMER, ADMIN, MANAGER | — | 200 `GAR<PaymentResponse>` | 404 | Cache 15 min |
| `POST /webhook` | Public, signed | `X-Signature: t=<epoch>,v1=<hex>` | 200 `GAR<PaymentResponse>` | 400, 401, 404, 409 `WEBHOOK_IN_PROGRESS` | Redis lock and seen key; DB update; Kafka `payment-events` |

Only `MOCK_GATEWAY` is implemented. Other providers return `400 UNSUPPORTED_PROVIDER`.

`PaymentResponse`: `id, order_id, amount, currency, status, provider, idempotency_key, provider_transaction_id, failure_reason, created_at, updated_at`.

**Signed webhook example.** The signature is `HMAC_SHA256(secret, "<timestamp>.<raw body>")`. Event types: `payment.succeeded`, `payment.failed`.

```bash
BODY='{"id":"evt_001","type":"payment.succeeded","data":{"order_id":"<ORDER_UUID>","amount":599.00}}'
TS=$(date +%s)
SIG=$(printf '%s.%s' "$TS" "$BODY" | openssl dgst -sha256 -hmac "$PAYMENT_MOCK_WEBHOOKSECRET" | awk '{print $NF}')
curl -X POST http://localhost:8080/api/payments/webhook \
  -H "Content-Type: application/json" -H "X-Signature: t=$TS,v1=$SIG" -d "$BODY"
```

### Dispatch — `/api/riders`

Any authenticated user can currently call these (⚠️ no role or ownership check).

| Method & URL | Body | Success | Errors | Side effects |
|---|---|---|---|---|
| `POST /{id}/location` | `{lat, lng}` | 200 `GAR<Void>` | 400 | Redis GEO and online key; tracking update for `PICKED_UP` orders |
| `GET /{id}/offers` | — | 200 `{ "offers": [{"offer_id","order_id"}] }` (**not wrapped**) | 500 | Cached 5 min |
| `POST /{id}/offers/{offerId}/accept` | — | 200 `GAR<{offerId,orderId,riderId,status,assignedAt}>` | 404; 409 `OFFER_NOT_PENDING`, `OFFER_EXPIRED`, `ORDER_LOCKED`, `RIDER_CAPACITY_FULL`, `ORDER_ALREADY_ASSIGNED` | Redis lock and counter; DB assignment; Kafka `dispatch-events` |

### Rider offer management — `/api/admin/riders`

| Method & URL | Roles | Body | Success | Errors | Side effects |
|---|---|---|---|---|---|
| `POST /offers` | ADMIN, MANAGER | `orderId`, `riderId`, optional `expiresAt` | 201 `GAR<RiderOfferResponse>` | 400, 409 `OFFER_ALREADY_EXISTS` | DB insert; cache eviction |
| `GET /{id}/offers` | RIDER, ADMIN, MANAGER | — | 200 `GAR<{offers}>` | 403 | Cache 30 s |
| `GET /{id}/offers/details` | RIDER, ADMIN, MANAGER | — | 200 `GAR<List<RiderOfferResponse>>` | 403 | Cache 30 s |
| `GET /offers/{offerId}` | RIDER, ADMIN, MANAGER | — | 200 `GAR<RiderOfferResponse>` | 404 | Cache 30 s |
| `POST /{id}/offers/{offerId}/accept` | RIDER, ADMIN, MANAGER | — | 200 `GAR<{accepted,offer_id,order_id,rider_id,accepted_at}>` | 404, 409 | Same dispatch acceptance as `/api/riders` |
| `DELETE /offers/{offerId}` | ADMIN, MANAGER | — | HTTP 200 (body `status` 204) | 404 | Soft delete; cache eviction |

### Location & tracking

| Method & URL | Roles | Body | Success | Errors | Side effects |
|---|---|---|---|---|---|
| `POST /api/admin/riders/{riderId}/location` | ADMIN, MANAGER | `orderId, lat, lng` | 200 `GAR<LocationResponse>` | 400, 403 | Cache and Kafka ⚠️ |
| `GET /api/orders/{orderId}/location` | CUSTOMER, RIDER, ADMIN, MANAGER | — | 200 `GAR<LocationResponse>` | 404 | Reads cache |
| `GET /api/orders/{orderId}/track` | CUSTOMER, RIDER, ADMIN, MANAGER | `Accept: text/event-stream` | 200 SSE stream | 403 | Registers emitter (30-minute timeout) |

SSE events: `connected` (text) and `location-update` (`{order_id, rider_id, lat, lng, updated_at}`). Browser `EventSource` cannot send `Authorization`, so use a fetch-based SSE client.

```bash
curl -N -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/orders/$ORDER_ID/track
```

### Support, evaluation and health

| Method & URL | Access | Body | Success | Errors | Side effects |
|---|---|---|---|---|---|
| `POST /api/support/ask` | Any authenticated | `orderId, question` | 200 `GAR<{orderId,currentStatus,answer,delayReason,estimatedEtaMinutes,grounded}>` | 400, 403 | Reads DB; may call Gemini |
| `POST /api/eval/actors` | Public, gated by `app.eval.enabled` | `riders, restaurants, customers, near{lat,lng}, rider_capacity` | 200 unwrapped actors with tokens | 403 text when disabled, 400 | Creates test users, **including admins and managers** |
| `GET /actuator/health` | Public | — | 200 `UP` | 503 | Checks configured dependencies |

An unknown order returns `200` with `currentStatus: "NOT_FOUND"`. ETAs are fixed estimates: 30 min (`PLACED`/`ACCEPTED`), 20 (`READY`), 12 (`PICKED_UP`).

> Never enable the evaluation hook on a public deployment.

---

## Design patterns

| Pattern | Where | Why |
|---|---|---|
| **Strategy** (login) | `LoginStrategy` → `PasswordLoginStrategy`, `OtpLoginStrategy` | One login endpoint; add methods without changing the flow |
| **Strategy** (email) | `EmailStrategy` → `UserOtpVerificationEmailStrategy`, chosen by `EmailStrategyResolver` | One class per template |
| **Strategy** (payments) | `PaymentGatewayStrategy` → `MockPaymentGatewayStrategy`, indexed by provider | Pluggable gateways |
| **Prototype** | `MasterEmailPrototype.clone()` | Reuses header and footer; each email mutates its own copy |
| **After-commit publish** | `PaymentServiceImpl` with `TransactionSynchronization` | Consumers never react to a rolled-back payment |

### How they work together: OTP notification

```mermaid
flowchart LR
    A["Register or send-otp"] --> O["OtpManager: store OTP in Redis"]
    O --> P["NotificationPublisher"]
    P --> T{{"notification-topic"}}
    T --> C["NotificationConsumer: 3 attempts"]
    C --> R["EmailStrategyResolver"]
    R --> S["OTP email strategy"]
    S --> M["Clone MasterEmailPrototype"]
    M --> SMTP["SMTP send"]
    C -. "attempts exhausted" .-> DLT{{"notification-topic-dlt"}}
```

The OTP path publishes directly, not after commit. For payments, the gateway Strategy starts the transaction, the webhook commits it, and the after-commit hook hands the result to the order consumer. After-commit is not a transactional outbox: a crash or send failure after commit can still lose the event.

---

## Redis/Valkey keyspace & TTLs

### Spring caches — `tomato:live:<cache>::<key>`

| Cache | TTL |
|---|---|
| `auth_otp`, `auth_otp_verify_attempts`, `order:location`, `rider_profile`, `rider_orders` | 5 min |
| `auth_otp_cooldown` | 1 min |
| `auth_otp_send_count`, `payments` | 15 min |
| `auth_refresh_token`, `auth_device_info`, `auth_token_version` | 7 days |
| `order_status`, `rider_offer_by_id`, `rider_offers_contract`, `rider_offers_detailed` | 30 s |
| `customer_orders` (and default) | 10 min |
| `orders`, `restaurant_menu` | 30 min |
| `payment_idempotency` | 24 h |

### Direct keys

| Key | Purpose | TTL |
|---|---|---|
| `tomato:live:rate_limit:{client}` | Fixed-window counter | 60 s |
| `tomato:live:jwt:blacklist:{token}` | Revoked token | Remaining lifetime |
| `riders:geo:active` | Rider positions (GEO) | None |
| `rider:online:{riderId}` | Heartbeat | 60 s |
| `tomato:live:dispatch:offered:{orderId}:{riderId}` | Duplicate-offer guard | 30 s |
| `order:lock:{orderId}` | Accept lock | 15 s |
| `tomato:live:rider:active_orders:{riderId}` | Capacity counter | None ⚠️ |
| `payment:idempotency:lock:{key}` | Initiation lock | 15 s |
| `payment:webhook:lock:{eventId}` | Webhook lock | 15 s |
| `payment:webhook:seen:{eventId}` | Replay guard | 24 h |

---

## Kafka topics

| Topic | Key | Producer → consumer (group) |
|---|---|---|
| `notification-topic` | recipient | `NotificationPublisher` → `NotificationConsumer` (`tomato-live-notification-group`) |
| `notification-topic-retry-*`, `notification-topic-dlt` | — | Retry and dead-letter handling (2 s backoff, doubling) |
| `payment-events` | orderId | Payment webhook → `PaymentEventConsumer` (`tomatolive-order-group` by default) |
| `order-ready-dispatch` | orderId | Order service → `DispatchKafkaConsumer` (`tomato-live-dispatch-group`) |
| `rider-location-updates` | orderId | Location service → `LocationEventConsumer` (`location-tracking-group`) |
| `dispatch-events` | orderId | `OFFER_CREATED`, `ORDER_ASSIGNED`; no consumer yet |

With `app.kafka.admin.auto-create-topics=true`, the app declares topics with 3 partitions and 1 replica by default (DLT: 1 partition).

---

## Run locally

**Prerequisites:** JDK 21, Docker with Compose, `openssl`.

`application.properties` is intentionally git-ignored. Supply your own file or [environment variables](#environment-variables), including Kafka serializer and deserializer settings.

```bash
# 1. Infrastructure credentials
cat > .env <<'EOF'
POSTGRES_USER=postgres
POSTGRES_PASSWORD=<choose-a-password>
REDIS_PASSWORD=<choose-a-password>
EOF

# 2. PostgreSQL, Redis, Kafka
chmod +x run-compose.sh smoke-test.sh mvnw
./run-compose.sh up

# 3. Application (after configuring properties)
./mvnw spring-boot:run

# 4. Tests
./mvnw test
```

The repository contains 97 `@Test` methods. They were not executed as part of writing this README.

---

## Docker & deployment

### Dockerfile

| Stage | Image | What it does |
|---|---|---|
| Build | `maven:3.9.6-eclipse-temurin-21` | Caches dependencies, then `mvn clean package -DskipTests` |
| Runtime | `eclipse-temurin:21-jre-alpine` | Copies the JAR and `kafka-truststore.jks`, exposes 8080 |

`JAVA_OPTS` sets container-aware heap (25% initial, 70% max), 224 MB metaspace and G1GC with a 200 ms pause target. The container runs as root (no `USER` instruction).

⚠️ `kafka-truststore.jks` is git-ignored, so place it in the project root before building. A clean checkout without it fails at `COPY`.

```bash
docker build -t <dockerhub-user>/tomato-live-backend:latest .
docker push <dockerhub-user>/tomato-live-backend:latest
docker run -d --name tomato-live-api -p 8080:8080 --env-file app.env <dockerhub-user>/tomato-live-backend:latest
```

### docker-compose.yaml

Compose runs **infrastructure only**, on the `tomato-net` network. It has no application service.

| Service | Image | Host port | From a container on `tomato-net` | Persistence |
|---|---|---|---|---|
| `postgres` | `pgvector/pgvector:pg16` | 5432 | `postgres:5432` | Volume `tomato_pgData` |
| `redis` | `redis:7-alpine` (password, AOF) | 6379 | `redis:6379` | `./data/redis` |
| `kafka` | `apache/kafka:3.8.0` (KRaft) | 9092 | `kafka:29092` | `./data/kafka` ⚠️ verify the broker log directory |

### run-compose.sh

Requires `.env` and `docker-compose.yaml` in the current directory.

| Command | Action |
|---|---|
| `./run-compose.sh up` | Start detached, show status |
| `./run-compose.sh down` | Stop and keep volumes |
| `./run-compose.sh restart` | Down, then up |
| `./run-compose.sh logs [service]` | Follow logs |
| `./run-compose.sh crash [service]` | Exit code, OOM flag, last 150 log lines |
| `./run-compose.sh ps` | Status |

### smoke-test.sh

It checks OpenAPI and health, pings Redis, sends a 115-request burst, compares `DBSIZE`, and posts a webhook twice.

```bash
BASE_URL=http://localhost:8080 HEALTH_PATH=/actuator/health \
SPRING_DATA_REDIS_HOST=localhost SPRING_DATA_REDIS_PORT=6379 \
SPRING_DATA_REDIS_PASSWORD=<redis-password> SPRING_DATA_REDIS_SSL_ENABLED=false \
./smoke-test.sh
```

⚠️ The script is behind the code:

- Its default health path `/api/health` does not exist.
- `/actuator/health` is exempt from rate limiting, so the burst cannot produce 429 there.
- Its webhook step sends `X-Webhook-Secret` and an old payload, so expect `401`. Use the signed example above.

### CI/CD — `.github/workflows/tomato-live-docker-auto.yml`

Triggers: push to `main` and manual dispatch. Deployments are serialized per branch and use the `production` environment.

```mermaid
flowchart LR
    G["Push to main or manual run"] --> B["Job: build-and-push"]
    B --> L["Docker Hub login"]
    L --> RP["Pull and re-push existing latest image"]
    RP --> D["Job: deploy-railway"]
    D --> CO["Checkout"]
    CO --> CLI["Install Railway CLI"]
    CLI --> UP["railway up --detach"]
    UP --> H{"Health returns 200? 18 tries, 10 s apart"}
    H -- Yes --> OK["Pass"]
    H -- No --> FAIL["Fail"]
```

Current state of the workflow:

- ⚠️ JDK setup, Maven tests and the image build are **commented out**. CI does not compile or test new commits.
- ⚠️ `railway up` uploads the checked-out source, not the image from the Docker Hub step. The git-ignored truststore is absent from that checkout unless provided another way.
- ⚠️ The health step reads `env.HEALTH_URL`, which the workflow never defines, so the check cannot pass as written. Add it under the job:

```yaml
    env:
      HEALTH_URL: ${{ vars.HEALTH_URL }}   # https://<your-app>.up.railway.app/actuator/health
```

| GitHub secret | Use |
|---|---|
| `DOCKERHUB_USERNAME`, `DOCKERHUB_TOKEN` | Registry login |
| `DOCKER_IMAGE` | Declared, used only by commented steps |
| `RAILWAY_TOKEN`, `RAILWAY_PROJECT_ID`, `RAILWAY_ENVIRONMENT_ID`, `RAILWAY_SERVICE_ID` | Deployment (the project ID is exported but not passed to `railway up`) |

Set application variables in the Railway service, with managed PostgreSQL, Redis/Valkey and Kafka endpoints.

---

## Environment variables

Placeholders only. Names follow Spring Boot relaxed binding (dots become underscores, dashes are removed).

```dotenv
# Database
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/tomato_live_db
SPRING_DATASOURCE_USERNAME=<db-user>
SPRING_DATASOURCE_PASSWORD=<db-password>
SPRING_JPA_HIBERNATE_DDLAUTO=update

# Redis / Valkey
SPRING_DATA_REDIS_HOST=<host>
SPRING_DATA_REDIS_PORT=6379
SPRING_DATA_REDIS_USERNAME=default
SPRING_DATA_REDIS_PASSWORD=<redis-password>
SPRING_DATA_REDIS_SSL_ENABLED=false        # true for managed TLS endpoints

# Kafka (also configure serializers, plus SSL/SASL for managed brokers)
SPRING_KAFKA_BOOTSTRAPSERVERS=localhost:9092
SPRING_KAFKA_CONSUMER_GROUPID=tomatolive-order-group
APP_KAFKA_ADMIN_AUTOCREATETOPICS=true
APP_KAFKA_TOPIC_PARTITIONS=3
APP_KAFKA_TOPIC_REPLICAS=1

# Mail
SPRING_MAIL_HOST=<smtp-host>
SPRING_MAIL_PORT=587
SPRING_MAIL_USERNAME=<smtp-user>
SPRING_MAIL_PASSWORD=<smtp-app-password>

# Security
APP_JWT_SECRET=<base64-key>                # openssl rand -base64 32
APP_JWT_ACCESSTOKENEXPIRATIONMS=900000
APP_JWT_REFRESHTOKENEXPIRATIONMS=604800000
PAYMENT_MOCK_WEBHOOKSECRET=<random-secret>
APP_EVAL_ENABLED=false

# Rate limiting
APP_RATELIMIT_ENABLED=true
APP_RATELIMIT_MAXREQUESTS=100
APP_RATELIMIT_WINDOWSECONDS=60

# AI support (optional)
LANGCHAIN4J_GOOGLEAIGEMINI_CHATMODEL_APIKEY=<gemini-key>
LANGCHAIN4J_GOOGLEAIGEMINI_CHATMODEL_MODELNAME=gemini-3.5-flash-lite
LANGCHAIN4J_GOOGLEAIGEMINI_CHATMODEL_TEMPERATURE=0.0

# Compose only
POSTGRES_USER=<db-user>
POSTGRES_PASSWORD=<db-password>
REDIS_PASSWORD=<redis-password>
```

---

## Troubleshooting

| Symptom | Likely cause and fix |
|---|---|
| Every protected call returns 403, log says `JWT validation failed` | Redis is unreachable, so the blacklist check throws. Check host, port, password and TLS |
| Redis timeouts or connection reset on a managed Valkey/Redis | TLS mismatch. Set `SPRING_DATA_REDIS_SSL_ENABLED=true`; with `redis-cli` use a `rediss://` URI |
| `WRONGPASS` or `NOAUTH` | Check username (often `default`) and password |
| Login returns 500 | Redis write failure, or missing or non-Base64 JWT secret |
| 403 with a valid-looking token | Expired, blacklisted or old `tokenVersion`. Log in again |
| `Redis rate limiter error, allowing request through` | Redis fault or error-body serialization (caveat 1) |
| Kafka connection or handshake errors | Use `localhost:9092` on the host, `kafka:29092` in Compose. For managed TLS, check truststore path and password |
| `/actuator/health` returns 503 | A dependency check is down: database, Redis or mail |
| No OTP email | Check SMTP settings and `notification-topic-dlt`. Phone OTP delivery is not implemented |
| No rider offer | Send a rider location within 60 s, within 5 km; check the capacity counter |
| Order stuck in `READY` | Offer expired, no rider found, or the event arrived before commit. Create an offer via `/api/admin/riders/offers` |
| Docker build fails at `COPY kafka-truststore.jks` | Add the file to the build context |

---

## Known caveats & roadmap

**Priority 1: correctness**

1. **JSON timestamps:** the custom Jackson 2 `ObjectMapper` does not register `JavaTimeModule`. Serializing `Instant` therefore fails in location caching and publishing, and in the 429 error body (the request then continues down the chain). Register the module and test with the application's own bean.
2. **Dispatch lifecycle:** add expiry and re-offer scheduling, publish `OrderReadyEvent` after commit (or use an outbox), and release rider capacity on delivery.
3. **Tracking cleanup:** call `completeOrderTracking` on delivery and cancellation.

**Priority 2: security hardening**

4. Enforce ownership on rider, offer, payment, tracking and support endpoints, including on cached order reads.
5. Restrict self-registration roles, and reject refresh tokens used as access tokens.
6. Validate payment order ownership and amount; scope idempotency keys per user.
7. Keep secrets, tokens and runtime data out of logs and version control.

**Priority 3: production readiness**

8. Restore build and test stages in CI and define `HEALTH_URL`.
9. SSE emitters are in memory: give each instance its own consumer group (or use Redis Pub/Sub) before scaling out.
10. Normalize identifiers consistently at registration and OTP verification; add SMS delivery.
11. Add real payment gateways, database migrations (Flyway or Liquibase), a CORS policy and proper 400 handling for malformed input.
