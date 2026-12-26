# 🍅 Tomato Live: Order Dispatch & Live Tracking Backend

> ⚠️ **Current status:** static code analysis shows the application will not start as committed (missing `DispatchService` implementation and duplicate route mappings). See [Code Review / Architecture Notes](#9-code-review--architecture-notes-important) first.

## Contents

1. [Project Overview & Tech Stack](#1-project-overview--tech-stack)
2. [API & Role-Wise Architecture](#2-complete-api--role-wise-architecture-flowchart)
3. [Order State Machine & Concurrency](#3-order-state-machine--concurrency-sequence-diagrams)
4. [Apache Kafka](#4-deep-dive-how-apache-kafka-is-used)
5. [Redis](#5-deep-dive-how-redis-is-used)
6. [API Reference](#6-complete-api-reference)
7. [Project Structure](#7-complete-project-file-structure)
8. [Setup, Run & Test](#8-local-setup-run--testing-instructions)
9. [Code Review Notes](#9-code-review--architecture-notes-important)

---

## 1. Project Overview & Tech Stack

A Spring Boot backend for a food-delivery platform covering:

- Registration and unified password/OTP login with JWT
- Order lifecycle with a state machine and idempotent creation
- Rider offers with Redis-locked acceptance
- Live rider tracking (Redis cache → Kafka → Server-Sent Events)
- Mock payment gateway with webhooks
- Order support assistant (LangChain4j + Gemini) with a deterministic fallback

| Component | Version / Value | Source |
|---|---|---|
| Java | 21 | `pom.xml` |
| Spring Boot | 4.1.4 | `pom.xml` |
| Spring starters | WebMVC, Data JPA, Data Redis, Kafka, Security, Validation, Mail | `pom.xml` (versions managed by Boot) |
| PostgreSQL | 16 (`pgvector/pgvector:pg16`, no vector features used in code) | `docker-compose.yaml` |
| Redis | 7 (`redis:7-alpine`, AOF enabled), Lettuce client | compose, properties |
| Apache Kafka | 3.8.0 (`apache/kafka:3.8.0`, KRaft, single node) | `docker-compose.yaml` |
| LangChain4j | 0.36.2 (`langchain4j`, `langchain4j-google-ai-gemini`) | `pom.xml` |
| Gemini model | `gemini-1.5-flash`, temperature `0.0` (retired model, see §9) | properties |
| JJWT | 0.12.6 | `pom.xml` |
| springdoc-openapi | 3.3.0 | `pom.xml` |
| Maven / Wrapper | 3.9.9 / 3.3.4 | `maven-wrapper.properties` |
| Lombok, PostgreSQL JDBC, Jackson JSR-310 | Boot-managed | `pom.xml` |

---

## 2. Complete API & Role-Wise Architecture Flowchart

The diagram shows what the code **declares**. §9 lists what currently conflicts or is not wired.

```mermaid
flowchart LR
    PUB(["Public"])
    CUS(["CUSTOMER"])
    RES(["RESTAURANT"])
    RID(["RIDER"])
    ADM(["ADMIN / MANAGER"])
    PGW(["Payment Gateway"])

    subgraph AUTH["AuthController"]
        A1["POST /api/auth/register"]
        A2["POST /api/auth/send-otp"]
        A3["POST /api/auth/login"]
        A4["POST /api/auth/refresh"]
        A5["POST /api/auth/logout"]
        A6["POST /api/auth/logout-all"]
    end

    subgraph EVAL["EvalController"]
        E1["POST /api/eval/actors"]
    end

    subgraph ORD["OrderController"]
        O1["POST /api/orders"]
        O2["GET /api/orders/{orderId}"]
        O3["GET /api/orders/my-orders"]
        O4["GET /api/orders/rider/my-orders"]
        O5["GET /api/orders/{orderId}/status"]
        O6["POST /api/orders/{orderId}/status"]
        O7["DELETE /api/orders/{orderId}"]
    end

    subgraph LOC["LocationController"]
        L1["POST /api/riders/{riderId}/location"]
        L2["GET /api/orders/{orderId}/location"]
        L3["GET /api/orders/{orderId}/track"]
    end

    subgraph DSP["DispatchController"]
        D1["POST /api/riders/{id}/location"]
        D2["GET /api/riders/{id}/offers"]
        D3["POST /api/riders/{id}/offers/{offerId}/accept"]
    end

    subgraph OFF["RiderOfferController"]
        R1["POST /api/riders/offers"]
        R2["GET /api/riders/{id}/offers"]
        R3["GET /api/riders/{id}/offers/details"]
        R4["GET /api/riders/offers/{offerId}"]
        R5["POST /api/riders/{id}/offers/{offerId}/accept"]
        R6["DELETE /api/riders/offers/{offerId}"]
    end

    subgraph PAY["PaymentController"]
        P1["POST /api/payments/initiate"]
        P2["GET /api/payments/orders/{orderId}"]
        P3["POST /api/payments/webhook"]
    end

    subgraph SUP["SupportController"]
        S1["POST /api/support/ask"]
    end

    PUB --> A1 & A2 & A3 & A4 & A5 & A6 & E1
    CUS --> O1 & O2 & O3 & O5 & O6 & O7 & L2 & L3 & P1 & P2 & S1
    RES --> O2 & O5 & O6 & S1
    RID --> O2 & O4 & O5 & O6 & L1 & L2 & L3 & D1 & D2 & D3 & R2 & R3 & R4 & R5 & S1
    ADM --> O2 & O5 & O6 & O7 & L1 & L2 & L3 & R1 & R2 & R3 & R4 & R5 & R6 & P2 & S1
    PGW -. "blocked: not permitAll" .-> P3

    PG[("PostgreSQL")]
    RD[("Redis")]
    KF{{"Kafka"}}
    SSE(["SSE stream"])
    AI(["Gemini AI"])
    SMTP(["Gmail SMTP"])

    A1 & A2 & A3 --> PG
    A1 & A2 --> RD
    A2 & A1 -- "notification-topic" --> KF
    A3 & A4 & A5 & A6 --> RD
    A4 & A6 --> PG
    E1 --> PG
    O1 & O2 & O3 & O4 & O5 & O6 & O7 --> PG
    O1 & O2 & O3 & O4 & O5 & O6 & O7 --> RD
    L1 --> RD
    L1 -- "rider-location-updates" --> KF
    L2 --> RD
    L3 --> RD
    L3 --> SSE
    KF -- "location consumer" --> SSE
    KF -- "notification consumer" --> SMTP
    D1 --> RD
    D2 & D3 -. "no service implementation" .-> PG
    D3 -.-> RD
    R1 & R2 & R3 & R4 & R5 & R6 --> PG
    R1 & R2 & R3 & R4 & R5 & R6 --> RD
    P1 & P2 & P3 --> PG
    P1 & P2 & P3 --> RD
    P3 -- "payment-events" --> KF
    S1 --> PG
    S1 --> AI
    KF -. "order-ready-dispatch (never published)" .-> D2
```

---

## 3. Order State Machine & Concurrency Sequence Diagrams

### 3.1 Order state machine (`OrderStatus` + `OrderServiceImpl`)

```mermaid
stateDiagram-v2
    [*] --> PLACED : CUSTOMER creates order
    PLACED --> ACCEPTED : owning RESTAURANT, ADMIN, MANAGER
    ACCEPTED --> READY : owning RESTAURANT, ADMIN, MANAGER
    READY --> PICKED_UP : assigned RIDER, ADMIN, MANAGER
    PICKED_UP --> DELIVERED : assigned RIDER, ADMIN, MANAGER
    PLACED --> CANCELLED : owning CUSTOMER, ADMIN, MANAGER
    ACCEPTED --> CANCELLED : owning CUSTOMER, ADMIN, MANAGER
    DELIVERED --> [*]
    CANCELLED --> [*]
```

- Illegal transitions return `409 Conflict`.
- `DELETE /api/orders/{orderId}` is a second way to cancel.
- Posting the current status returns the order unchanged, **before** any role check.
- No wired code assigns `orders.rider_id`, so a RIDER cannot currently perform `PICKED_UP` or `DELIVERED`.

### 3.2 First-Accept-Wins offer acceptance (`RiderOfferServiceImpl`)

This is the only implemented acceptance flow.

```mermaid
sequenceDiagram
    autonumber
    participant A as Rider A
    participant B as Rider B
    participant S as RiderOfferService
    participant R as Redis
    participant DB as PostgreSQL

    A->>S: POST /api/riders/{A}/offers/{offerA}/accept
    B->>S: POST /api/riders/{B}/offers/{offerB}/accept
    S->>DB: Load each offer by id + riderId (not deleted)
    Note over S: Reject if missing (404), not PENDING (409) or expired (409)
    S->>R: SETNX lock:order:assign:{orderId} = A (TTL 5s)
    R-->>S: true
    S->>R: SETNX lock:order:assign:{orderId} = B (TTL 5s)
    R-->>S: false
    S-->>B: 409 ORDER_ASSIGNMENT_IN_PROGRESS
    S->>R: GET order:assigned:{orderId}
    R-->>S: null
    S->>DB: Offer A status = ACCEPTED
    S->>DB: Other PENDING offers for the order = EXPIRED
    S->>R: SET order:assigned:{orderId} = A (no TTL)
    S->>R: Release lock if still owned by A
    S->>DB: Commit transaction
    S-->>A: 200 accepted = true
    Note over DB: The orders table is NOT updated (TODO in code)
```

### 3.3 Designed but not implemented (`DispatchService`)

`DispatchController` documents a stronger design, but `DispatchService` has no implementation class:

| Building block | Exists in code | Called anywhere |
|---|---|---|
| `tryLockOrderForAccept` (`order:lock:{orderId}`, 15s) | Yes | No |
| `OrderRepository.assignRiderIfSearching` (`WHERE rider_id IS NULL AND status = ?`) | Yes | No |
| Rider capacity check (`active_orders < capacity`) | No (described in API docs only) | No |

---

## 4. Deep Dive: How Apache Kafka Is Used

| Topic | Producer | Consumer | Consumer Group | Retry / DLT | Message Key | Purpose |
|---|---|---|---|---|---|---|
| `notification-topic` (3 partitions, 1 replica) | `NotificationPublisher` (called by `OtpManager`) | `NotificationConsumer` | `tomato-live-notification-group` | `@RetryableTopic`: 3 attempts, 2000 ms delay ×2; DLT suffix `-dlt` | recipient (email/phone) | Async OTP delivery |
| `notification-topic-dlt` (1 partition) | Spring Kafka retry infrastructure | None (no `@DltHandler`) | n/a | Final dead-letter topic | original key | Failed notifications |
| `order-ready-dispatch` (auto-created) | `DispatchEventProducer` (**never called**) | `DispatchKafkaConsumer` | `tomato-live-dispatch-group` | No explicit config (framework default error handling) | `orderId` | Find riders within 5 km (max 100) and create an offer |
| `rider-location-updates` (auto-created) | `LocationEventProducer`; also `LocationSseService.publishToKafka` (not used in production flow) | `LocationEventConsumer` | `location-tracking-group` | No explicit config | `orderId` | Fan location updates out to SSE clients |
| `payment-events` (auto-created) | `PaymentServiceImpl.handleWebhook` | None in `src/main` (test group `payment-integration-test-group`) | n/a | None | `orderId` | Emit `eventType`, `orderId`, `paymentId`, `amount` |

Retry topics for `notification-topic` are created by Spring Kafka in addition to the DLT.

**Serialization:** String keys; `JsonSerializer` / `JsonDeserializer` values; trusted packages `com.tomatolive.*`; `auto-offset-reset=earliest`. Topic auto-creation is enabled on the broker.

---

## 5. Deep Dive: How Redis Is Used

### 5.1 `RedisCacheManager` caches

Key format: `tomato:live:<cacheName>::<key>`. Null values are not cached. Default TTL is 10 minutes.

| Cache name | TTL | Cache key | Used in |
|---|---|---|---|
| `order_status` | 30s | orderId | `@Cacheable getOrderStatus`; evicted by `updateOrderStatus`, `cancelOrder` |
| `orders` | 30m | orderId | `@Cacheable getOrderById`; evicted by `updateOrderStatus`, `cancelOrder` |
| `customer_orders` | 10m | customer id | `@Cacheable getMyOrders`; evicted by `createOrder`, `updateOrderStatus`, `cancelOrder` |
| `rider_orders` | 5m | rider id | `@Cacheable getRiderOrders`; evicted by `updateOrderStatus` |
| `payments` | 15m | orderId | `@Cacheable getPaymentByOrderId`; evicted by `initiatePayment` and webhook (programmatic) |
| `payment_idempotency` | 24h | n/a | Configured, **unused** |
| `rider_profile` | 5m | n/a | Configured, **unused** |
| `restaurant_menu` | 30m | n/a | Configured, **unused** |
| `auth_otp` | 5m | identifier (lowercased) | `OtpManager` |
| `auth_otp_cooldown` | 1m | identifier | `OtpManager` resend cooldown |
| `auth_otp_send_count` | 15m (reset on each send) | identifier | Max 5 sends |
| `auth_otp_verify_attempts` | 5m (reset on each failure) | identifier | Max 5 wrong guesses |
| `auth_refresh_token` | 7d | userId | `RefreshTokenServiceImpl` (one token per user) |
| `auth_device_info` | 7d | userId | Written and evicted, never read |
| `auth_token_version` | 7d | userId | Token revocation check, DB fallback |
| `order:location` ¹ | 10m | orderId | `LocationSseService` (last known location, JSON string) |
| `rider_offer_by_id` ¹ | 10m | offerId | `@Cacheable getOfferById`; evicted on accept, delete |
| `rider_offers_contract` ¹ | 10m | riderId | `@Cacheable getActiveOffersContract`; evicted on create, accept, delete |
| `rider_offers_detailed` ¹ | 10m | riderId | `@Cacheable getDetailedOffersForRider`; evicted on create, accept, delete |

¹ Not declared in `RedisCacheConfig`; created at runtime with the default TTL.

### 5.2 Raw Redis keys

| Key / pattern | Structure | TTL | Written by | Purpose |
|---|---|---|---|---|
| `riders:geo:active` | GEO (sorted set) | None | `RiderLocationRedisService` | Rider coordinates for radius search |
| `rider:online:{riderId}` | String (`true`) | 60s | `RiderLocationRedisService` | Online heartbeat |
| `order:lock:{orderId}` | String (riderId), SETNX | 15s | `tryLockOrderForAccept` (unused) | Designed accept lock |
| `lock:order:assign:{orderId}` | String (riderId), SETNX | 5s | `RiderOfferServiceImpl` | Active accept lock |
| `order:assigned:{orderId}` | String (riderId) | **None** | `RiderOfferServiceImpl` | Marks order as taken |
| `payment:idempotency:lock:{idempotencyKey}` | String, SETNX | 15s | `PaymentServiceImpl` | Block concurrent initiation |
| `payment:webhook:lock:{providerTransactionId}` | String, SETNX | 15s | `PaymentServiceImpl` | Block concurrent webhooks |
| `tomato:live:jwt:blacklist:{token}` | String (`revoked`) | Token's remaining lifetime | `JwtUtils` | Logout blacklist |

`RiderLocationRedisService` uses the JSON-serializing `RedisTemplate`, so its values and GEO members are JSON-encoded.

---

## 6. Complete API Reference

### Cross-cutting behaviour

**Success envelope, `GlobalApiResponse<T>`** (`data` omitted when null):

```json
{
  "success": true,
  "status": 200,
  "message": "Order status retrieved successfully.",
  "data": {},
  "trackerId": "REQ-a1b2c3d4",
  "timestamp": "2026-01-01T00:00:00Z"
}
```

**Error envelope, `ApiErrorResponse`:**

```json
{
  "timestamp": "2026-01-01T00:00:00Z",
  "status": 400,
  "error": "Bad Request",
  "code": "VALIDATION_FAILED",
  "message": "One or more fields failed validation",
  "path": "/api/orders",
  "validationErrors": { "restaurantId": "Restaurant ID is required" },
  "trackerId": "REQ-a1b2c3d4"
}
```

**`RequestTrackerFilter` (`X-Request-Id`):** reuses the incoming header or generates `REQ-xxxxxxxx`, puts it in MDC as `requestTrackerId`, echoes it in the response header, and fills `trackerId`.

**Authentication:** `Authorization: Bearer <accessToken>`.

**Behaviour that applies to all endpoints:**

- A missing, expired or invalid JWT on a protected route is rejected by Spring Security, typically as **403 without the `ApiErrorResponse` body** (no custom entry point).
- Malformed JSON, invalid enum values, invalid UUIDs and unsupported methods fall into the catch-all handler and return **500**.
- Bean validation failures return **400** `VALIDATION_FAILED`.
- **GA(T)** below means `GlobalApiResponse<T>`.

### 6.1 Authentication (`AuthController`)

#### Unified login: `POST /api/auth/login`

There is **no separate verify-OTP endpoint**.

| `loginType` | `secret` | Rules |
|---|---|---|
| `PASSWORD` | Account password | Account must be verified (not `INACTIVE`) |
| `OTP` | 6-digit OTP | A successful check activates an `INACTIVE` account |

```json
{ "loginType": "OTP", "identifier": "user@example.com", "secret": "123456" }
```

| Method | Endpoint | Roles / Auth | Headers | Request Body | Response | Status Codes |
|---|---|---|---|---|---|---|
| POST | `/api/auth/register` | Public | none | `name`, `identifier` (email or Indian phone), `authProvider`, `role`, `password` (min 6, upper, lower, digit, one of `@$!%*?&`) | GA(`RegisterResponse`: name, email, phone, status) | 201, 400, 403, 409 |
| POST | `/api/auth/send-otp` | Public | none | `identifier` (max 100), `purpose` (`LOGIN`, `REGISTRATION`, `PASSWORD_RESET`, `ORDER_DELIVERY`) | GA(`RegisterResponse`) | 200, 400 (user not found, cooldown, limit), 403, 409 |
| POST | `/api/auth/login` | Public | `X-Device-Info` or `User-Agent` (optional) | `loginType`, `identifier`, `secret` | GA(`LoginResponse`: id, name, email, phone, role, accessToken, refreshToken, tokenType) | 200, 400 (user not found, unverified, OTP errors), 403 (suspended, locked), 409 (wrong password, unknown loginType) |
| POST | `/api/auth/refresh` | Public route, refresh token required | `X-Refresh-Token` | none | GA(`RefreshTokenResponse`: accessToken, refreshToken, tokenType) | 200, 400 (missing), 401, 403, 500 (expired or malformed JWT) |
| POST | `/api/auth/logout` | Public route, refresh token required | `X-Refresh-Token` | none | GA(Void) | 200, 401 (missing), 500 (invalid JWT) |
| POST | `/api/auth/logout-all` | Public route, refresh token required | `X-Refresh-Token` | none | GA(Void) | 200, 400, 401 (missing), 500 (invalid JWT) |

### 6.2 Evaluation hook (`EvalController`)

| Method | Endpoint | Roles / Auth | Headers | Request Body | Response | Status Codes |
|---|---|---|---|---|---|---|
| POST | `/api/eval/actors` | **Public**, gated only by `app.eval.enabled` | none | `riders`, `restaurants`, `customers` (≥0), `near{lat,lng}` (required, unused), `rider_capacity` (≥1, default 2, echoed only) | Raw JSON (no envelope): `riders[{id,token,capacity}]`, `restaurants`, `customers`, `admins`, `managers` | 200, 400, 403 (disabled, plain string) |

`admins` and `managers` are each created in the same number as `customers`.

### 6.3 Orders (`OrderController`)

All require an `ACTIVE` user (otherwise 403) and `Authorization: Bearer`.

`OrderResponse`: `id, customerId, riderId, restaurantId, restaurantLat, restaurantLng, deliveryLat, deliveryLng, totalAmount, status, createdAt, updatedAt`.

| Method | Endpoint | Roles / Auth | Headers | Request Body | Response | Status Codes |
|---|---|---|---|---|---|---|
| POST | `/api/orders` | CUSTOMER | Bearer, `Idempotency-Key` (optional) | `restaurantId`, `totalAmount` (≥0.01), `restaurantLat`, `restaurantLng`, `deliveryLat`, `deliveryLng`, `deliveryAddress` (max 500) | GA(`OrderResponse`) | 201, 400, 403 |
| GET | `/api/orders/{orderId}` | All five roles; linked owner or ADMIN/MANAGER | Bearer | none | GA(`OrderResponse`) | 200, 403, 404 |
| GET | `/api/orders/my-orders` | CUSTOMER | Bearer | none | GA(`List<OrderResponse>`) | 200, 403 |
| GET | `/api/orders/rider/my-orders` | RIDER | Bearer | none | GA(`List<OrderResponse>`) | 200, 403 |
| GET | `/api/orders/{orderId}/status` | All five roles; linked owner or ADMIN/MANAGER | Bearer | none | GA(`{id, status}`) | 200, 403, 404 |
| POST | `/api/orders/{orderId}/status` | All five roles; per-transition rules (§3.1) | Bearer | `status` | GA(`OrderResponse`) | 200, 400, 403, 404, 409 |
| DELETE | `/api/orders/{orderId}` | Owning CUSTOMER, ADMIN, MANAGER | Bearer | none | GA(`OrderResponse`) | 200, 403, 404, 409 |

### 6.4 Live location (`LocationController`)

`LocationResponse`: `order_id, rider_id, lat, lng, updated_at`.

| Method | Endpoint | Roles / Auth | Headers | Request Body | Response | Status Codes |
|---|---|---|---|---|---|---|
| POST | `/api/riders/{riderId}/location` | RIDER, ADMIN, MANAGER | Bearer | `orderId`, `lat`, `lng` | GA(`LocationResponse`) | 200, 400, 403, 500 (route conflict) |
| GET | `/api/orders/{orderId}/location` | CUSTOMER, RIDER, ADMIN, MANAGER | Bearer | none | GA(`LocationResponse`) | 200, 403, 404 |
| GET | `/api/orders/{orderId}/track` | CUSTOMER, RIDER, ADMIN, MANAGER | Bearer, `Accept: text/event-stream` | none | SSE: events `connected`, `location-update`; 30 min timeout | 200, 403 |

### 6.5 Dispatch (`DispatchController`)

No `@PreAuthorize`: any authenticated user is allowed.

| Method | Endpoint | Roles / Auth | Headers | Request Body | Response | Status Codes (as documented) |
|---|---|---|---|---|---|---|
| POST | `/api/riders/{id}/location` | Any authenticated | Bearer | `lat`, `lng` | GA(Void) | 200, 400, 403, 500 (route conflict) |
| GET | `/api/riders/{id}/offers` | Any authenticated | Bearer | none | Raw `{"offers":[{"offer_id","order_id"}]}` | 200, 403 |
| POST | `/api/riders/{id}/offers/{offerId}/accept` | Any authenticated | Bearer | none | GA(`AcceptOfferResponse`: offerId, orderId, riderId, status, assignedAt) | 200, 403, 404, 409 |

### 6.6 Rider offers (`RiderOfferController`)

`RiderOfferResponse`: `offer_id, order_id, rider_id, status, expiresAt, createdAt, updatedAt, deleted, deletedAt`.

| Method | Endpoint | Roles / Auth | Headers | Request Body | Response | Status Codes |
|---|---|---|---|---|---|---|
| POST | `/api/riders/offers` | ADMIN, MANAGER | Bearer | `orderId`, `riderId`, `expiresAt` (optional, default now + 30s) | GA(`RiderOfferResponse`) | 201, 400, 403, 409 |
| GET | `/api/riders/{id}/offers` | RIDER, ADMIN, MANAGER | Bearer | none | GA(`{offers:[{offer_id, order_id}]}`) | 200, 403 |
| GET | `/api/riders/{id}/offers/details` | RIDER, ADMIN, MANAGER | Bearer | none | GA(`List<RiderOfferResponse>`) | 200, 403 |
| GET | `/api/riders/offers/{offerId}` | RIDER, ADMIN, MANAGER | Bearer | none | GA(`RiderOfferResponse`) | 200, 403, 404 |
| POST | `/api/riders/{id}/offers/{offerId}/accept` | RIDER, ADMIN, MANAGER | Bearer | none | GA(`{accepted, offer_id, order_id, rider_id, accepted_at}`) | 200, 403, 404, 409 |
| DELETE | `/api/riders/offers/{offerId}` | ADMIN, MANAGER | Bearer | none | GA(Void), soft delete | HTTP 200 (body `status` = 204), 403, 404 |

### 6.7 Payments (`PaymentController`)

`PaymentResponse`: `id, order_id, amount, currency, status, provider, idempotency_key, provider_transaction_id, failure_reason, created_at, updated_at`.

| Method | Endpoint | Roles / Auth | Headers | Request Body | Response | Status Codes |
|---|---|---|---|---|---|---|
| POST | `/api/payments/initiate` | CUSTOMER | Bearer | `order_id`, `amount` (≥1.00), `currency` (default `INR`), `provider`, `idempotency_key` | GA(`PaymentResponse`) | 200, 400, 403, 409 |
| GET | `/api/payments/orders/{orderId}` | CUSTOMER, ADMIN, MANAGER | Bearer | none | GA(`PaymentResponse`) | 200, 403, 404, 500 (several payments for one order) |
| POST | `/api/payments/webhook` | Meant for the gateway; **currently requires JWT** | Bearer (as configured) | `provider_transaction_id`, `status`, `signature`, `failure_reason` (optional) | GA(`PaymentResponse`) | 200, 400, 401 (bad signature), 403, 404, 409 |

Providers in the enum: `MOCK_GATEWAY`, `RAZORPAY`, `STRIPE`, `UPI`, `COD`. **Only `MOCK_GATEWAY` is implemented**; the rest return 400 `UNSUPPORTED_PROVIDER`.

### 6.8 AI support (`SupportController`)

| Method | Endpoint | Roles / Auth | Headers | Request Body | Response | Status Codes |
|---|---|---|---|---|---|---|
| POST | `/api/support/ask` | Any authenticated | Bearer | `orderId`, `question` | GA(`{orderId, currentStatus, answer, delayReason, estimatedEtaMinutes, grounded}`) | 200 (also for unknown order, `currentStatus = NOT_FOUND`), 400, 403 |

- Gemini is given one tool, `getOrderDetailsForSupport`.
- If the key is missing or the call fails, a rule-based answer is returned.
- Delay rules (minutes since last update): PLACED/ACCEPTED > 15, READY > 5, PICKED_UP > 25.
- Static ETA: PLACED/ACCEPTED 30, READY 20, PICKED_UP 12.

---

## 7. Complete Project File Structure

```text
.
├── .mvn/wrapper/maven-wrapper.properties   # Wrapper and Maven versions
├── data/redis/appendonlydir/               # Redis runtime data (should NOT be committed)
├── docker-compose.yaml                     # PostgreSQL, Redis, Kafka
├── run-compose.sh                          # up / down / restart / logs / crash / ps helper
├── mvnw, mvnw.cmd                          # Maven wrapper scripts
├── pom.xml                                 # Build and dependencies
└── src
    ├── main
    │   ├── resources/application.properties        # DB, Redis, mail, JWT, Gemini, Kafka settings
    │   └── java/com/tomatolive
    │       ├── TomatoLiveBackendApplication.java   # Entry point, UTC, @EnableAsync
    │       ├── common
    │       │   ├── config
    │       │   │   ├── AppConfig.java                  # ObjectMapper bean
    │       │   │   ├── CustomUserDetailsService.java   # Load user by email or phone
    │       │   │   ├── KafkaTopicConfig.java           # Notification topic and DLT
    │       │   │   ├── LangChainConfig.java            # Gemini assistant bean
    │       │   │   ├── OpenApiConfig.java              # Swagger metadata and security schemes
    │       │   │   ├── RedisCacheConfig.java           # Templates, cache names, TTLs
    │       │   │   └── SecurityConfig.java             # Stateless filter chain, public routes
    │       │   ├── dto
    │       │   │   ├── GlobalApiResponse.java          # Success envelope
    │       │   │   ├── NotificationEvent.java          # Kafka notification payload
    │       │   │   └── RequestContextInfo.java         # Parsed request headers
    │       │   ├── entity/GlobalRecord.java            # UUID id, audit and soft-delete fields
    │       │   ├── enums
    │       │   │   ├── DomainModule.java               # Event source module
    │       │   │   ├── NotificationChannel.java        # Empty (values commented out)
    │       │   │   ├── NotificationEventType.java      # Event types
    │       │   │   ├── NotificationTemplateType.java   # Template identifiers
    │       │   │   └── OtpPurpose.java                 # Reason for an OTP
    │       │   ├── exception
    │       │   │   ├── ApiErrorResponse.java           # Error envelope
    │       │   │   ├── ApiException.java               # Base exception (status + code)
    │       │   │   ├── BadRequestException.java        # 400
    │       │   │   ├── ConflictException.java          # 409
    │       │   │   ├── ForbiddenException.java         # 403
    │       │   │   ├── GlobalExceptionHandler.java     # Central error mapping
    │       │   │   ├── ResourceNotFoundException.java  # 404
    │       │   │   ├── TooManyRequestsException.java   # 429 (unused)
    │       │   │   └── UnauthorizedException.java      # 401
    │       │   ├── filter/RequestTrackerFilter.java    # X-Request-Id correlation
    │       │   ├── kafka/NotificationPublisher.java    # Publishes notification events
    │       │   ├── security
    │       │   │   ├── JwtAuthenticationFilter.java    # Blacklist, expiry, token version
    │       │   │   └── UserPrincipal.java              # Authenticated user
    │       │   └── util
    │       │       ├── JwtUtils.java                   # Create, parse, blacklist tokens
    │       │       ├── NormalizedIdentifierHelper.java # Email / phone normalization
    │       │       ├── OtpManager.java                 # OTP generation, limits, verification
    │       │       ├── RequestContextUtil.java         # Header extraction
    │       │       └── ValidateUserStatus.java         # Account status rules
    │       └── modules
    │           ├── auth
    │           │   ├── controller/AuthController.java          # Auth endpoints
    │           │   ├── dto/
    │           │   │   ├── LoginRequest.java                   # Login input
    │           │   │   ├── LoginResponse.java                  # User and tokens
    │           │   │   ├── RefreshTokenRequest.java            # Unused (header is used)
    │           │   │   ├── RefreshTokenResponse.java           # Rotated tokens
    │           │   │   ├── RegisterRequest.java                # Registration input
    │           │   │   ├── RegisterResponse.java               # Registration result
    │           │   │   └── ResendOtpRequest.java               # Send-OTP input
    │           │   ├── entity/User.java                        # users table
    │           │   ├── enums/{AuthProvider,Role,UserStatus}.java
    │           │   ├── helper/AuthNotificationHelper.java      # Builds OTP events
    │           │   ├── repository/AuthRepository.java          # User queries
    │           │   └── service/
    │           │       ├── login/LoginService.java             # Login contract
    │           │       ├── login/LoginStrategy.java            # Strategy contract
    │           │       ├── login/impl/LoginServiceImpl.java    # Login, refresh, logout
    │           │       ├── login/strategy/OtpLoginStrategy.java
    │           │       ├── login/strategy/PasswordLoginStrategy.java
    │           │       ├── refreshToken/RefreshTokenService.java
    │           │       ├── refreshToken/imp/RefreshTokenServiceImpl.java   # Redis sessions
    │           │       ├── registration/RegistrationService.java
    │           │       └── registration/impl/RegistrationServiceImpl.java  # Register, send OTP
    │           ├── dispatch
    │           │   ├── controller/DispatchController.java      # Location, offers, accept
    │           │   ├── dto/AcceptOfferResponse.java            # Accept result
    │           │   ├── dto/RiderLocationUpdateRequest.java     # GPS ping
    │           │   ├── dto/RiderOfferItem.java                 # Offer entry
    │           │   ├── dto/RiderOffersResponse.java            # Offer list
    │           │   ├── kafka/DispatchEventProducer.java        # order-ready producer
    │           │   ├── kafka/DispatchKafkaConsumer.java        # Nearby rider matching
    │           │   ├── kafka/OrderReadyEvent.java              # Event payload
    │           │   ├── service/DispatchService.java            # Interface, no implementation
    │           │   └── service/RiderLocationRedisService.java  # GEO, heartbeat, lock
    │           ├── eval
    │           │   ├── controller/EvalController.java          # Test actor endpoint
    │           │   ├── dto/{EvalActorsRequest,EvalActorsResponse}.java
    │           │   └── service/EvalService.java                # Creates users and tokens
    │           ├── location
    │           │   ├── controller/LocationController.java      # Update, read, track
    │           │   ├── dto/{LocationResponse,LocationUpdateEvent,LocationUpdateRequest}.java
    │           │   ├── kafka/LocationEventProducer.java        # Publishes updates
    │           │   ├── kafka/LocationEventConsumer.java        # Pushes to SSE
    │           │   ├── service/LocationService.java            # Contract
    │           │   ├── service/impl/LocationServiceImpl.java   # Cache then publish
    │           │   └── service/LocationSseService.java         # SSE emitters and cache
    │           ├── notification
    │           │   ├── channel/email/EmailChannelService.java  # Sends HTML mail
    │           │   ├── channel/email/EmailStrategy.java        # Template contract
    │           │   ├── channel/email/EmailStrategyResolver.java
    │           │   ├── channel/email/MasterEmailPrototype.java # Header/footer prototype
    │           │   ├── channel/email/Strategy/UserOtpVerificationEmailStrategy.java
    │           │   ├── kafka/NotificationConsumer.java         # Consume, retry, DLT
    │           │   ├── service/NotificationService.java        # Contract
    │           │   └── service/AsyncNotificationService.java   # @Async path (unused)
    │           ├── order
    │           │   ├── controller/OrderController.java         # Order endpoints
    │           │   ├── dto/{CreateOrderRequest,OrderResponse,UpdateOrderStatusRequest}.java
    │           │   ├── entity/Order.java                       # orders table, @Version
    │           │   ├── enums/OrderStatus.java                  # State machine
    │           │   ├── repository/OrderRepository.java         # Queries, conditional assign
    │           │   ├── service/OrderService.java               # Contract
    │           │   └── service/impl/OrderServiceImpl.java      # RBAC and caching
    │           ├── payment
    │           │   ├── controller/PaymentController.java       # Initiate, read, webhook
    │           │   ├── dto/{PaymentInitiateRequest,PaymentResponse,PaymentWebhookRequest}.java
    │           │   ├── entity/Payment.java                     # payments table
    │           │   ├── enums/{PaymentProvider,PaymentStatus}.java
    │           │   ├── repository/PaymentRepository.java       # Payment queries
    │           │   ├── service/PaymentService.java             # Contract
    │           │   ├── service/impl/PaymentServiceImpl.java    # Locks, cache, events
    │           │   ├── strategy/PaymentGatewayStrategy.java    # Gateway contract
    │           │   └── strategy/MockPaymentGatewayStrategy.java
    │           ├── rider
    │           │   ├── controller/RiderOfferController.java    # Offer endpoints
    │           │   ├── dto/{AcceptOfferResponse,RiderOfferRequest,RiderOfferResponse,RiderOffersResponse}.java
    │           │   ├── entity/RiderOffer.java                  # rider_offers, 30s expiry
    │           │   ├── enums/OfferStatus.java                  # Offer states
    │           │   ├── repository/RiderOfferRepository.java    # Offer queries
    │           │   ├── service/RiderOfferService.java          # Contract
    │           │   └── service/impl/RiderOfferServiceImpl.java # Accept lock and caching
    │           └── support
    │               ├── controller/SupportController.java       # Ask endpoint
    │               ├── dto/{SupportAskRequest,SupportAskResponse}.java
    │               ├── enums/DelayReason.java                  # Delay categories
    │               ├── service/SupportService.java             # Contract
    │               ├── service/impl/SupportServiceImpl.java    # AI with fallback
    │               ├── service/SupportAiAssistant.java         # LangChain4j interface
    │               └── service/SupportToolService.java         # @Tool, delay, ETA
    └── test/java/com/tomatolive
        ├── TomatoLiveBackendApplicationTests.java              # Context load
        └── modules
            ├── location/controller/LocationControllerTest.java # Web slice, roles
            ├── location/service/LocationServiceImplTest.java   # Unit
            ├── location/service/LocationSseServiceTest.java    # Unit, cache and Kafka
            ├── payment/PaymentControllerTest.java              # Web slice, filters off
            ├── payment/PaymentIntegrationTest.java             # Real DB, Redis, Kafka
            ├── support/SupportControllerTest.java              # Web slice, validation
            └── support/SupportServiceImplTest.java             # Unit, AI and fallback
```

---

## 8. Local Setup, Run & Testing Instructions

### Prerequisites

- JDK 21
- Docker with Docker Compose

### 1. Create `.env` (never commit it)

```bash
cat > .env <<'EOF'
POSTGRES_USER=postgres
POSTGRES_PASSWORD=change-me
REDIS_PASSWORD=change-me-too
EOF
```

### 2. Start the infrastructure

```bash
chmod +x run-compose.sh mvnw
./run-compose.sh up
# or: docker compose --env-file .env up -d
./run-compose.sh ps
```

Services: PostgreSQL `5432`, Redis `6379`, Kafka `9092`. The database `tomato_live_db` is created automatically.

### 3. Override application secrets

```bash
export SPRING_DATASOURCE_PASSWORD=change-me
export SPRING_DATA_REDIS_PASSWORD=change-me-too
export SPRING_MAIL_USERNAME=you@example.com
export SPRING_MAIL_PASSWORD=your-app-password
export APP_JWT_SECRET="$(openssl rand -base64 32)"
export APP_EVAL_ENABLED=false
export GEMINI_API_KEY=your-key   # optional
```

### 4. Build and run

Fix the startup blockers in §9 first.

```bash
./mvnw clean package -DskipTests
./mvnw spring-boot:run
```

- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`

Schema is managed by Hibernate (`ddl-auto=update`).

### 5. Test

```bash
# Unit tests (no infrastructure needed)
./mvnw test -Dtest='LocationServiceImplTest,LocationSseServiceTest,SupportServiceImplTest'

# Web slice tests
./mvnw test -Dtest='LocationControllerTest,PaymentControllerTest,SupportControllerTest'

# Full suite, including integration tests (needs Compose services)
./mvnw test
```

`PaymentIntegrationTest` and `TomatoLiveBackendApplicationTests` load the full context, so they depend on the blockers being fixed.

### 6. Stop

```bash
./run-compose.sh down
./run-compose.sh logs kafka    # troubleshooting
./run-compose.sh crash kafka
```

---

## 9. Code Review / Architecture Notes (Important)

These findings come from reading the code. Nothing was compiled or executed.

### 🔴 Startup blockers and route conflicts

| # | Issue | Effect | Fix |
|---|---|---|---|
| 1 | `DispatchService` has no implementation | `DispatchController` and `DispatchKafkaConsumer` cannot be created; startup fails | Implement it, or remove both |
| 2 | `GET /api/riders/{id}/offers` is mapped in `DispatchController` and `RiderOfferController` | Ambiguous mapping; startup fails | Keep one |
| 3 | `POST /api/riders/{id}/offers/{offerId}/accept` is mapped in both | Ambiguous mapping; startup fails | Keep one |
| 4 | `POST /api/riders/{id}/location` (Dispatch) and `POST /api/riders/{riderId}/location` (Location) match the same URL | Ambiguous handler at request time (500); neither GEO nor tracking updates work over HTTP | Merge into one handler that does both |

### 🔴 Critical security

| # | Issue |
|---|---|
| 1 | **Secrets committed** in `application.properties`: DB and Redis passwords, Gmail app password, JWT signing secret. Rotate all of them and purge Git history. |
| 2 | **Redis AOF data committed** under `data/redis/`, with keys for OTPs, refresh tokens and blacklisted JWTs. Remove it, and add `data/` and `.env` to `.gitignore`. |
| 3 | `/api/eval/**` is `permitAll()` and `app.eval.enabled=true`, so **anyone can mint ADMIN tokens**. |
| 4 | Public registration accepts any `role`, including `ADMIN` and `MANAGER`. |
| 5 | Re-registering an unverified identifier overwrites its password and role. |
| 6 | The JWT filter does not check the `type` claim, so a refresh token works as an access token. |
| 7 | Logout blacklists the refresh token only. The access token stays valid, and its lifetime is set to 7 days. |
| 8 | `getOrderById` and `getOrderStatus` are cached by `orderId` only. A cache hit **skips the ownership and status checks**. |
| 9 | Posting the current status to `POST /api/orders/{id}/status` returns the order to any permitted role without an ownership check. |
| 10 | No ownership checks on rider offer, rider location, tracking, payment or support endpoints (IDOR). |
| 11 | The refresh token is logged at INFO in `AuthController`. |
| 12 | Account status is enforced on order and auth flows only; suspended users with a token can still use other endpoints. |

### 🟠 Security config gaps

- `POST /api/payments/webhook` is missing from `permitAll()`, although its own Javadoc says it must be public.
- The webhook "signature" is a static shared secret compared as a string (default `mock-secret-key`), not an HMAC of the payload. Fix this before making the route public.
- `/actuator/health` is permitted, but Actuator is not a dependency.
- `cors(withDefaults())` has no `CorsConfigurationSource`, so cross-origin browser clients are not configured.
- Browser `EventSource` cannot send an `Authorization` header, so SSE needs a fetch-based client or another auth method.

### 🟠 Functional bugs

**Dispatch and orders**

- `publishOrderReady` is never called; moving to `READY` does not trigger dispatch.
- Accepting an offer does not set `orders.rider_id`.
- `order:assigned:{orderId}` has no TTL and is written before commit. A failed commit leaves the order unassignable.
- Marking an expired offer `EXPIRED` is rolled back by the exception thrown right after.
- The accept lock is released before the transaction commits.
- `completeOrderTracking` is never called on delivery or cancellation, and `removeRider` is never called.
- Offer creation does not check that the order or rider exists.
- Cached offer lists can show expired offers for up to 10 minutes.
- Idempotency keys for orders and payments are not scoped to a user.

**Auth and notifications**

- Registration stores the **raw** identifier, but lookups use the normalized one (lowercased email, 10-digit phone). Mixed-case or `+91` sign-ups may never be found again.
- OTPs are stored under the normalized identifier but verified with the raw one, causing false `OTP_EXPIRED`.
- Phone OTPs use channel `PHONE`, which `NotificationConsumer` does not support, so they end up in the DLT. SMS and PUSH send nothing.
- `userName` is inserted into OTP email HTML without escaping.
- The OTP travels in plain text in the Kafka payload.

**Payments**

- Order existence, ownership and amount are not validated.
- Several payments per order are allowed, but `findByOrderId` expects one.
- Locks are released and `payment-events` is sent before the database commit. Consider an outbox or an after-commit listener.

**Error handling**

- `ForbiddenException` and `UnauthorizedException` use the first argument as the message. Clients see codes such as `ACCOUNT_SUSPENDED` in `message`, with a generic `code`.
- `ResourceNotFoundException("PAYMENT_NOT_FOUND", msg)` calls the `(resource, id)` constructor and produces a garbled message.
- Wrong password returns 409 instead of 401; an illegal state transition uses code `ACCESS_DENIED`.

### 🟡 Configuration and design

- `gemini-1.5-flash` has been retired by Google. The fallback hides the failure; move to a currently supported model (and check LangChain4j compatibility).
- **Verify:** `RedisSerializer.json()` may not restore concrete types on cache hits (DTOs, lists, enums). Add a real Redis round-trip test.
- SSE emitters are in memory and all instances share one consumer group, so tracking breaks with more than one instance.
- No `ErrorHandlingDeserializer`, so a malformed record can stall a consumer.
- OpenAPI defines `BearerAuth` while controllers reference `bearerAuth`.
- The Compose healthcheck names `product_db` instead of `tomato_live_db`.
- `UserPrincipal.isAccountNonLocked()` returns `false` and uses a field that is never set (latent NPE).
- Soft-delete flags are not filtered for users, orders or payments.

### Suggested fix order

1. Rotate secrets and remove committed data.
2. Disable the eval hook and restrict registration roles.
3. Resolve the four startup and routing issues.
4. Fix authorization and caching checks.
5. Connect `READY` → dispatch → offer → order assignment.