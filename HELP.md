# Tomato Live: Low-Level Design

**27 Dec 2026** · `@can you sugges a sign-in and sign-up page desigen`

---

## 1. Scope and module breakdown

Tomato Live is a single Spring Boot 4.1.4 deployable (Java 21) split into feature modules over PostgreSQL, Redis/Valkey and Kafka. This LLD describes the code as it stands and marks target design changes as **Target**. It comes from static reading of the repository; the application was not run.

### `common`

| Class | Responsibility |
| :--- | :--- |
| `RequestTrackerFilter` | Highest precedence. Sets `X-Request-Id` and MDC `requestTrackerId` |
| `JwtAuthenticationFilter` | Blacklist, expiry and `tokenVersion` checks, then builds `UserPrincipal` |
| `RateLimitFilter` | Fixed window, 100 requests per 60 s by default. Fails open |
| `SecurityConfig` | Stateless chain, public route list, method security, BCrypt |
| `GlobalExceptionHandler` | Maps `ApiException` subclasses and validation errors to `ApiErrorResponse` |
| `GlobalRecord` | Mapped superclass: UUID id, audit timestamps, soft-delete fields |
| `JwtUtils` | Signs, parses and blacklists tokens |
| `OtpManager` | 6-digit OTP, cooldown, send and verify limits |
| `RedisCacheConfig` | `RedisCacheManager` with per-cache TTLs, key prefix `tomato:live:` |
| `KafkaTopicConfig` | Declares topics when `app.kafka.admin.auto-create-topics=true` |
| `LangChainConfig` | Builds `SupportAiAssistant` with Gemini and tools. Throwing stub without an API key |
| `NotificationPublisher` | Validates and sends `NotificationEvent` to Kafka |

### Feature modules

| Module | Entry points | Core classes | Owns |
| :--- | :--- | :--- | :--- |
| `auth` | `/api/auth/**` | `RegistrationServiceImpl`, `LoginServiceImpl`, `RefreshTokenServiceImpl` | `users`, sessions |
| `order` | `/api/orders/**` | `OrderServiceImpl`, `PaymentEventConsumer` | `orders`, state machine |
| `payment` | `/api/payments/**` | `PaymentServiceImpl`, `PaymentGatewayStrategy` | `payments`, webhook |
| `dispatch` | `/api/riders/**` | `DispatchServiceImpl`, `DispatchKafkaConsumer`, `RiderLocationRedisService` | Matching, assignment, GEO |
| `rider` | `/api/admin/riders/**` | `RiderOfferServiceImpl` | `rider_offers` administration |
| `location` | `/api/orders/{id}/track`, `/location` | `LocationServiceImpl`, `LocationSseService` | Live tracking |
| `notification` | Kafka listener | `NotificationConsumer`, `EmailStrategyResolver`, `EmailChannelService` | Email delivery |
| `support` | `POST /api/support/ask` | `SupportServiceImpl`, `SupportToolService` | Grounded answers |
| `eval` | `POST /api/eval/actors` | `EvalService` | Test actors and tokens, gated by `app.eval.enabled` |

Modules share repositories directly. For example, `dispatch`, `support` and `order` all read or write through `OrderRepository` and `PaymentRepository`.

> **Target:** route every order state change through `OrderService`, so authorization, transition rules, cache eviction and events live in one place.

---

## 2. Design patterns and class responsibilities

Three Strategy families isolate variation, and one Prototype reuses the email layout.

| Pattern | Contract | Implementations | Selection | Extension rule |
| :--- | :--- | :--- | :--- | :--- |
| Strategy | `LoginStrategy`: `supports`, `authenticate` | `PasswordLoginStrategy`, `OtpLoginStrategy` | `LoginServiceImpl` streams the list and takes the first `supports(loginType)` | Add a `@Component` |
| Strategy | `PaymentGatewayStrategy`: `getProvider`, `initiatePayment`, `verifyWebhookSignature` | `MockPaymentGatewayStrategy` | `EnumMap` built at `@PostConstruct`; duplicates fail startup | Add a `@Component` for a provider |
| Strategy | `EmailStrategy`: `supports`, `send` | `UserOtpVerificationEmailStrategy` | `EmailStrategyResolver` takes the first match | One class per template |
| Prototype | `MasterEmailPrototype.clone()` | Static `MASTER_TEMPLATE` in `EmailChannelService` | Clone, set subject and body, assemble | Shallow copy is safe while all fields are `String` |

> **Gap:** webhook verification is implemented inside `PaymentServiceImpl`. The strategy’s `verifyWebhookSignature` is never used. **Target:** resolve the strategy from the webhook route and let each gateway verify its own scheme.

### Strategies, prototype and DTOs

```mermaid
classDiagram
    direction LR
    class LoginStrategy {
        <<interface>>
        +supports(String) boolean
        +authenticate(User, LoginRequest) User
    }
    class PaymentGatewayStrategy {
        <<interface>>
        +getProvider() PaymentProvider
        +initiatePayment(Payment) String
        +verifyWebhookSignature(String, String) boolean
    }
    class EmailStrategy {
        <<interface>>
        +supports(NotificationEvent) boolean
        +send(NotificationEvent) void
    }
    class LoginRequest {
        <<record>>
        String loginType
        String identifier
        String secret
    }
    class NotificationEvent {
        <<record>>
        String eventId
        String recipient
        String channel
        NotificationTemplateType templateName
        Map payload
    }
    class MasterEmailPrototype {
        String headerHtml
        String footerHtml
        String dynamicBody
        String subject
        +clone() MasterEmailPrototype
        +assembleFullEmail() String
    }
    LoginStrategy <|.. PasswordLoginStrategy
    LoginStrategy <|.. OtpLoginStrategy
    PaymentGatewayStrategy <|.. MockPaymentGatewayStrategy
    EmailStrategy <|.. UserOtpVerificationEmailStrategy
    LoginServiceImpl o-- LoginStrategy
    PaymentServiceImpl o-- PaymentGatewayStrategy
    EmailStrategyResolver o-- EmailStrategy
    NotificationConsumer --> EmailStrategyResolver
    UserOtpVerificationEmailStrategy --> EmailChannelService
    EmailChannelService --> MasterEmailPrototype : clones
    LoginStrategy ..> LoginRequest
    EmailStrategy ..> NotificationEvent
```

### Services, repositories and records

```mermaid
classDiagram
    direction LR
    class JpaRepository {
        <<interface>>
    }
    class OrderRepository {
        <<interface>>
        +findByIdempotencyKey(String) Optional
        +assignRiderIfSearching(UUID, UUID, OrderStatus, OrderStatus) int
    }
    class PaymentRepository {
        <<interface>>
        +findByOrderId(UUID) Optional
        +findByIdempotencyKey(String) Optional
    }
    class RiderOfferRepository {
        <<interface>>
        +expireOtherOffersForOrder(UUID, UUID) int
    }
    class AuthRepository {
        <<interface>>
        +findByEmail(String) Optional
        +findByPhone(String) Optional
    }
    class CreateOrderRequest {
        <<record>>
        UUID restaurantId
        BigDecimal totalAmount
        String deliveryAddress
    }
    class OrderReadyEvent {
        <<record>>
        UUID orderId
        double restaurantLat
        double restaurantLng
        Instant readyAt
    }
    class OrderResponse {
        <<DTO>>
        UUID id
        UUID riderId
        OrderStatus status
    }
    JpaRepository <|-- OrderRepository
    JpaRepository <|-- PaymentRepository
    JpaRepository <|-- RiderOfferRepository
    JpaRepository <|-- AuthRepository
    OrderService <|.. OrderServiceImpl
    PaymentService <|.. PaymentServiceImpl
    DispatchService <|.. DispatchServiceImpl
    RiderOfferService <|.. RiderOfferServiceImpl
    OrderServiceImpl --> OrderRepository
    OrderServiceImpl --> PaymentRepository
    OrderServiceImpl --> DispatchEventProducer
    PaymentServiceImpl --> PaymentRepository
    DispatchServiceImpl --> OrderRepository
    DispatchServiceImpl --> RiderOfferRepository
    DispatchServiceImpl --> RiderLocationRedisService
    RiderOfferServiceImpl --> RiderOfferRepository
    LoginServiceImpl --> AuthRepository
    OrderServiceImpl ..> CreateOrderRequest
    OrderServiceImpl ..> OrderResponse
    DispatchEventProducer ..> OrderReadyEvent
```

---

## 3. Database schema and entity design

Four tables share the `GlobalRecord` superclass and reference each other by plain UUID, with no JPA relationships or declared foreign keys. Column names below assume Spring Boot’s default `snake_case` naming. The repository has no migration scripts.

```mermaid
erDiagram
    USERS ||..o{ ORDERS : "customer, restaurant, rider"
    ORDERS ||..o{ PAYMENTS : order_id
    ORDERS ||..o{ RIDER_OFFERS : order_id
    USERS ||..o{ RIDER_OFFERS : rider_id
    USERS {
        uuid id PK
        string email UK
        string phone UK
        string password_hash
        string role
        string status
        int token_version
    }
    ORDERS {
        uuid id PK
        uuid customer_id
        uuid restaurant_id
        uuid rider_id
        string status
        decimal total_amount
        string idempotency_key UK
        long version
    }
    PAYMENTS {
        uuid id PK
        uuid order_id
        decimal amount
        string status
        string provider
        string idempotency_key UK
    }
    RIDER_OFFERS {
        uuid id PK
        uuid order_id
        uuid rider_id
        string status
        timestamp expires_at
    }
```

### Shared columns (`GlobalRecord`)

| Column | Rule |
| :--- | :--- |
| `id` | UUID primary key, `GenerationType.UUID`, immutable |
| `created_at`, `updated_at` | Hibernate timestamps, not null |
| `is_deleted` | Not null, default `false` |
| `deleted_at` | Set or cleared by `@PrePersist` and `@PreUpdate` to match `is_deleted` |

### Tables

| Table | Columns beyond the shared set | Constraints and indexes |
| :--- | :--- | :--- |
| `users` | `name(120)`, `email(160)`, `phone(20)`, `password_hash`, `auth_provider`, `google_id`, `role`, `status`, `token_version` | Unique `email`, unique `phone` |
| `orders` | `customer_id`, `restaurant_id`, `rider_id`, `status(30)`, `total_amount(10,2)`, restaurant and delivery lat/lng, `delivery_address(500)`, `idempotency_key(128)`, `version` | Unique `idempotency_key`; indexes on `customer_id`, `rider_id`, `status`; `@Version` |
| `payments` | `order_id`, `amount(10,2)`, `currency(3)`, `status`, `provider`, `idempotency_key`, `provider_transaction_id`, `failure_reason` | Unique `idempotency_key`; non-unique index on `order_id` |
| `rider_offers` | `order_id`, `rider_id`, `status`, `expires_at` | No secondary indexes |

### Enum states (stored as strings)

| Enum | Values |
| :--- | :--- |
| `Role` | `CUSTOMER`, `MANAGER`, `RESTAURANT`, `RIDER`, `ADMIN` |
| `UserStatus` | `ACTIVE`, `INACTIVE`, `SUSPENDED`, `LOCKED` |
| `OrderStatus` | `PLACED`, `ACCEPTED`, `READY`, `PICKED_UP`, `DELIVERED`, `CANCELLED` |
| `PaymentStatus` | `PENDING`, `SUCCESS`, `FAILED`, `REFUNDED` |
| `PaymentProvider` | `MOCK_GATEWAY`, `RAZORPAY`, `STRIPE`, `UPI`, `COD` |
| `OfferStatus` | `PENDING`, `ACCEPTED`, `EXPIRED`, `REJECTED` |

### Soft delete and locking

- Only `RiderOfferRepository` filters on `deleted = false`. Users, orders and payments have the columns but no filter.
- Only `Order` has `@Version`. The JPQL bulk update `assignRiderIfSearching` does not increment it, so its `WHERE` clause is the real guard.

### Target changes

- Add indexes on `rider_offers (rider_id, status, expires_at)` and `(order_id, status)`.
- Add a partial unique index on `payments (order_id)` for `PENDING` and `SUCCESS`. `findByOrderId` expects at most one row, but a retry after failure creates a second.
- Scope order idempotency to `(customer_id, idempotency_key)`.
- Manage the schema with Flyway or Liquibase, and add foreign keys.

---

## 4. Concurrency, idempotency and state machines

The database is the final guard for assignment; Redis locks reduce contention in front of it.

### Order state machine

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> ACCEPTED : payment SUCCESS or restaurant
    PLACED --> CANCELLED
    ACCEPTED --> READY : restaurant
    ACCEPTED --> CANCELLED
    READY --> PICKED_UP : offer accepted
    PICKED_UP --> DELIVERED : assigned rider
    DELIVERED --> [*]
    CANCELLED --> [*]
```

- `OrderStatus.canTransitionTo` holds the legal graph. `ADMIN` and `MANAGER` may perform any legal transition.
- Manual `ACCEPTED` requires a `SUCCESS` payment, otherwise `409 PAYMENT_REQUIRED`.
- Posting the current status returns early, before the role and ownership checks.
- Cancelling a paid order does not refund it.

### Order `Idempotency-Key`

1. Trim the header; blank means no idempotency.
2. If an order has the key, return it (`201`).
3. Otherwise `saveAndFlush`; the unique column blocks a second row.
4. On `DataIntegrityViolationException`, re-read by key.

Step 4 runs inside the failed transaction, which PostgreSQL marks aborted, so a truly concurrent duplicate is expected to return `500`. The key is not scoped to the customer. **Target:** catch outside the transaction, re-read in a new one, scope the key per customer and compare a request hash.

### Payment initiation and webhook

| Step | Mechanism |
| :--- | :--- |
| Initiation | `payment:idempotency:lock:{key}` (`SETNX`, 15 s), then lookup by key, then by order |
| Signature | `X-Signature: t=<epoch>,v1=<hex>`; HMAC-SHA256 of `t.rawBody`; constant-time compare |
| Drift | Rejected if more than 300 s from server time |
| Replay | `payment:webhook:seen:{eventId}` for 24 h |
| Concurrency | `payment:webhook:lock:{eventId}` for 15 s, then a second seen check |
| Terminal states | `SUCCESS` and `REFUNDED` are never overwritten |
| Publish | `payment-events` sent in `afterCommit`, keyed by `orderId` |

The seen key is written and the lock released before commit, so a rolled-back transaction can still suppress the gateway’s retry. After-commit publishing can also lose an event. **Target:** a `webhook_events` table with a unique event ID plus a transactional outbox.

### First-Accept-Wins dispatch

| Layer | Mechanism | Guards against |
| :--- | :--- | :--- |
| 1 | `order:lock:{orderId}` (`SETNX`, 15 s, owner-checked release) | Parallel accepts for one order |
| 1 | `INCR tomato:live:rider:active_orders:{riderId}`, limit 2 | Rider over-assignment |
| 2 | `UPDATE ... SET rider_id, status=PICKED_UP WHERE status=READY AND rider_id IS NULL` | Double assignment, even if the lock fails |
| Cleanup | `expireOtherOffersForOrder` | Competing offers staying open |

- The owner-checked release is a `GET` then `DEL`, which is not atomic. **Target:** a Lua compare-and-delete.
- The capacity counter has no TTL and is not decremented on delivery, so a rider is blocked after two orders.
- Assignment sets `PICKED_UP` immediately. **Target:** add an `ASSIGNED` state and let the rider confirm pickup.

### GEO matching and live tracking

- Riders are stored in `riders:geo:active`; `rider:online:{id}` expires after 60 s. The GEO set itself is never pruned.
- Search is 5 km, nearest first, 100 candidates, then filtered by heartbeat. Stale entries can crowd out online riders.
- The first eligible rider receives one 30 s offer. No scheduler expires it or offers the next rider.
- The last location is cached under `order:location` for 5 minutes, then published to `rider-location-updates` keyed by `orderId`.
- SSE emitters are held in memory with a 30-minute timeout; new subscribers get the cached point first.

### Auth sessions

| Concern | Behavior |
| :--- | :--- |
| Access and refresh | Defaults 15 minutes and 7 days (configurable) |
| Rotation | Each refresh stores a new token under `auth_refresh_token::{userId}`; the old one no longer matches |
| Sessions | One refresh token per user, so a new login replaces the previous device |
| Blacklist | `tomato:live:jwt:blacklist:{token}`, TTL equal to remaining lifetime |
| Logout | Blacklists the refresh token only; the access token remains valid until expiry |
| Logout-all | Increments `users.token_version` and refreshes the cache, revoking all older tokens |
| Token type | The filter does not check `type`, so a refresh token is accepted as an access token |

**Target:** require `type=ACCESS` in the filter, store sessions per device and detect refresh-token reuse.

---

## 5. Sequence diagrams

These show the code paths as written, with failure branches where they change the outcome.

### 5.1 Order, payment webhook and dispatch

```mermaid
sequenceDiagram
    autonumber
    actor C as Customer
    actor G as Gateway
    actor S as Restaurant
    participant O as OrderService
    participant P as PaymentService
    participant DB as PostgreSQL
    participant R as Redis
    participant K as Kafka
    participant D as DispatchService
    C->>O: POST /api/orders with Idempotency-Key
    O->>DB: insert PLACED
    C->>P: POST /api/payments/initiate
    P->>R: SETNX idempotency lock 15s
    P->>DB: insert PENDING
    G->>P: POST /api/payments/webhook with X-Signature
    P->>P: verify HMAC and 300s drift
    P->>R: check seen key, SETNX event lock
    P->>DB: update to SUCCESS
    P->>R: set seen key 24h
    P-->>K: payment-events after commit
    K->>O: PaymentEventConsumer
    O->>DB: PLACED to ACCEPTED
    S->>O: POST status READY
    O->>DB: update READY
    O-->>K: order-ready-dispatch before commit
    K->>D: DispatchKafkaConsumer
    D->>R: GEO radius 5 km and heartbeat filter
    D->>DB: load order
    alt order is READY and unassigned
        D->>R: SETNX offered key 30s
        D->>DB: insert PENDING offer
        D-->>K: dispatch-events OFFER_CREATED
    else commit not yet visible
        D->>D: skip, no retry
    end
```

### 5.2 Atomic First-Accept-Wins

```mermaid
sequenceDiagram
    autonumber
    actor A as Rider A
    actor B as Rider B
    participant D as DispatchService
    participant R as Redis
    participant DB as PostgreSQL
    participant K as Kafka
    A->>D: accept offer A
    B->>D: accept offer B, same order
    D->>DB: load offer, check PENDING and expiry
    D->>R: SETNX order lock for A
    R-->>D: acquired
    D->>R: SETNX order lock for B
    R-->>D: refused
    D-->>B: 409 ORDER_LOCKED
    D->>R: INCR active orders for A
    alt count above 2
        D->>R: DECR and release lock
        D-->>A: 409 RIDER_CAPACITY_FULL
    else capacity available
        D->>DB: conditional UPDATE to PICKED_UP
        alt 0 rows
            D->>R: DECR and release lock
            D-->>A: 409 ORDER_ALREADY_ASSIGNED
        else 1 row
            D->>DB: offer ACCEPTED, expire competitors
            D-->>K: dispatch-events ORDER_ASSIGNED
            D->>R: release lock
            D-->>A: 200 assigned
        end
    end
```

Competing offers exist only if they were added through the admin API, because automatic dispatch creates one.

### 5.3 Live GPS ping, SSE replay and fan-out

```mermaid
sequenceDiagram
    autonumber
    actor Ri as Rider
    actor C as Customer
    participant API as DispatchController
    participant L as LocationService
    participant R as Redis
    participant K as Kafka
    participant E as LocationSseService
    C->>E: GET /api/orders/id/track
    E-->>C: event connected
    E->>R: read order:location
    opt cached point exists
        E-->>C: event location-update
    end
    Ri->>API: POST /api/riders/id/location
    API->>R: GEOADD and heartbeat 60s
    loop each PICKED_UP order of this rider
        API->>L: updateRiderLocation
        L->>R: cache last point 5 min
        L->>K: rider-location-updates keyed by orderId
        K->>E: LocationEventConsumer
        E-->>C: event location-update
    end
```

> ⚠️ **As written, the cache and publish steps are expected to fail.** `AppConfig` builds a Jackson 2 `ObjectMapper` without `JavaTimeModule`, so `LocationUpdateEvent.updatedAt` cannot be serialized and the error is only logged. See section 6.

### 5.4 Grounded AI support

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant S as SupportServiceImpl
    participant DB as PostgreSQL
    participant A as SupportAiAssistant
    participant M as Gemini
    participant T as SupportToolService
    U->>S: POST /api/support/ask
    S->>DB: findById
    alt order not found
        S-->>U: 200 NOT_FOUND, no model call
    else order found
        S->>T: classify delay and estimate ETA
        S->>A: answerOrderQuestion
        alt model call succeeds
            A->>M: system prompt and question
            M->>T: Tool getOrderDetailsForSupport
            T->>DB: findById
            T-->>M: status, delay reason, ETA
            M-->>A: answer text
            A-->>S: answer
        else error or no API key
            A-->>S: exception
            S->>S: build deterministic fallback
        end
        S-->>U: status, answer, delayReason, ETA, grounded true
    end
```

Status, delay reason and ETA come from code, not the model. The answer text is not validated, the tool call is requested by prompt rather than enforced, and `grounded` is always `true`. The tool also accepts any order ID the model passes. **Target:** bind the tool to the authorized order ID, check ownership first and report whether the fallback was used.

---

## 6. Edge cases, failure modes and code caveats

The blocking issues are authorization gaps, the timestamp serialization error and an incomplete dispatch lifecycle.

### Redis/Valkey connectivity and TLS

Managed Valkey needs `spring.data.redis.ssl.enabled=true` (a `rediss://` URI for `redis-cli`). Local Compose Redis is plaintext with a password. `application.properties` is not in the repository, so the deployed TLS settings are unverified.

| Component | When Redis is unavailable | Mode |
| :--- | :--- | :--- |
| `RateLimitFilter` | Logs a warning and lets the request through | Fail open |
| `JwtAuthenticationFilter` | Blacklist check throws; request stays unauthenticated (403) | Fail closed |
| Login and OTP | Cache calls throw; no cache error handler is configured | Fail closed |
| Payment initiation and webhook | Lock call throws; nothing is written | Fail closed |
| Order reads using `@Cacheable` | Expected to return 500 rather than fall back to the database | Fail closed |
| Dispatch and GEO | Search and accept fail | Fail closed |

**Target:** keep security checks fail-closed, add a `CacheErrorHandler` for read caches and set explicit command timeouts.

### Kafka retries and dead letters

| Listener | Retry behavior |
| :--- | :--- |
| `NotificationConsumer` | `@RetryableTopic`: 3 attempts, 2 s backoff doubling, then `notification-topic-dlt` |
| Payment, dispatch, location | No explicit handler in code; Spring Kafka defaults apply, with no DLT |

- No DLT handler or replay tool exists.
- Phone OTPs use channel `PHONE`, which the consumer rejects, so they end in the DLT.
- `order-ready-dispatch` is published before commit, and `dispatch-events` has no consumer.
- Location fan-out breaks with several instances, because one consumer group delivers each partition to only one of them.

### Repository gaps

| Priority | Gap | Effect | Target fix |
| :--- | :--- | :--- | :--- |
| **P0** | `/api/riders/**` has no role or ownership check | Any signed-in user can move riders or accept offers | `@PreAuthorize` and match the path ID to the principal |
| **P0** | Registration accepts any role; enabled eval hook mints admin tokens | Privilege escalation | Restrict roles; keep eval off outside tests |
| **P0** | `getOrderById` and `getOrderStatus` cache by `orderId` only | A cache hit skips authorization | Authorize before the cached lookup |
| **P0** | Payment and support endpoints lack ownership checks; amount is not compared with the order | Data exposure and underpayment | Validate owner and amount |
| **P0** | Redis data files are committed under `data/redis/` | Tokens and emails exposed | Purge history, rotate the JWT secret |
| **P1** | Jackson 2 mapper lacks `JavaTimeModule` | Location tracking fails; 429 body cannot be written, so limiting is bypassed | Register the module |
| **P1** | `DispatchServiceImpl` moves `READY` straight to `PICKED_UP` | No assigned-but-not-collected state | Add `ASSIGNED` |
| **P1** | `RiderOfferServiceImpl.acceptOffer` has a TODO to sync the order | The service marks the offer accepted but never assigns the order; `order:assigned:{id}` has no TTL | Delegate to `DispatchService` and remove the duplicate path |
| **P1** | No offer expiry job or re-offer; capacity never released | Orders stick in `READY`; riders stop matching | Scheduler plus release on delivery |
| **P2** | `completeOrderTracking` is never called | Emitters stay until timeout | Call it on delivery and cancellation |
| **P2** | Identifiers are stored raw but looked up normalized | Mixed-case or `+91` sign-ups may not be found | Normalize once, store that |
| **P2** | CI image build and tests are commented out; `HEALTH_URL` is undefined | Changes ship unverified; health step fails | Restore the steps and define the variable |

### Edge cases to cover in tests

The existing tests were not run for this review. Add integration tests with real PostgreSQL, Redis and Kafka for:

- Two concurrent orders with one `Idempotency-Key`.
- A webhook whose transaction rolls back and is then retried.
- `READY` consumed before the order commit is visible.
- Parallel accepts, and an accept on an expired offer. The `EXPIRED` write currently rolls back with the exception.
- Location serialization and the `429` response using the application’s own `ObjectMapper`.