# Architecture

Tomato Live takes a food order from payment to the customer's door. It finds the nearest rider, makes sure two riders never get the same order, and shows the rider moving on the customer's screen.

1. [System diagram](#system-diagram)
2. [Life of an order](#life-of-an-order)
3. [Dispatch under concurrency](#dispatch-under-concurrency)
4. [Rider locations at scale](#rider-locations-at-scale)
5. [Live tracking and ETA](#live-tracking-and-eta)
6. [Payments](#payments)
7. [AI support](#ai-support)
8. [Data model](#data-model)
9. [Security](#security)
10. [Trade-offs](#trade-offs)

## System diagram

```mermaid
flowchart LR
    client["Web app / API client"] -->|HTTPS| gateway["gateway<br/>JWT, rate limits, /docs"]
    provider["Payment provider"] -->|signed webhook| gateway

    gateway --> auth
    gateway --> order
    gateway --> payment
    gateway --> dispatch
    gateway -->|SSE| tracking
    gateway --> ai["ai-support"]

    order <-->|events| mq[["RabbitMQ"]]
    payment <-->|events| mq
    dispatch <-->|events| mq
    mq -->|events| tracking

    dispatch -->|"GEO + last seen"| redis[("Redis")]
    redis -->|"location pub/sub"| tracking
    gateway -->|token buckets| redis

    ai -->|read-only tools| order
    ai -->|read-only tools| tracking
    ai --> gemini["Gemini"]

    auth --- authdb[("auth_db")]
    order --- orderdb[("order_db")]
    payment --- paymentdb[("payment_db")]
    dispatch --- dispatchdb[("dispatch_db")]
    tracking --- trackingdb[("tracking_db")]
```

Only the gateway is reachable from outside. In production, Caddy sits in front of it and the web app to add HTTPS. Services call each other over HTTP only when they need an answer now, such as "is this rider assigned to this order?". Everything else is an event.

**Events are never lost or applied twice.** A service saves its change and the event in the same transaction (outbox). A publisher sends the event and marks it done after RabbitMQ confirms it. The consumer stores the event id with its own change (inbox), so a repeated event does nothing. Failed messages are retried after 5 seconds, 30 seconds and 5 minutes, then moved to a dead letter queue.

## Life of an order

```mermaid
stateDiagram-v2
    [*] --> PLACED: customer, with Idempotency-Key
    PLACED --> ACCEPTED: restaurant, only once paid
    ACCEPTED --> READY: restaurant
    READY --> PICKED_UP: assigned rider
    PICKED_UP --> DELIVERED: assigned rider
    PLACED --> CANCELLED: customer or restaurant
    ACCEPTED --> CANCELLED: restaurant
    READY --> CANCELLED: restaurant
    DELIVERED --> [*]
    CANCELLED --> [*]
```

- An admin can make every move in the diagram too. Any other move returns `409`, and the right move by the wrong person returns `403`.
- Each change locks the order row, so two requests at once are handled one after the other. Every change is written to `order_audit`.
- **Creating twice:** the `Idempotency-Key` and a hash of the request are stored with the order. The same request again returns the first order. The same key with a different body returns `409`.
- Cancelling a paid order marks its payment for a refund.

## Dispatch under concurrency

`order.ready` arrives through RabbitMQ, so searching never happens inside the restaurant's HTTP request.

```mermaid
sequenceDiagram
    participant O as order
    participant Q as RabbitMQ
    participant D as dispatch
    participant R as Redis GEO
    participant P as dispatch_db
    participant A as Rider

    O->>Q: order.ready
    Q->>D: create dispatch job
    D->>R: riders within 1, 3, 5, 10 km, nearest first
    D->>P: one transaction: reserve a slot + save the offer
    A->>D: accept
    alt within 30 seconds
        D->>P: one transaction: offer accepted + assignment
        D->>Q: dispatch.rider.assigned
        D-->>A: 200
    else too late
        D->>P: offer expired, slot released, job searching again
        D-->>A: 410
        D->>R: look for the next rider
    end
```

**How double assignment is prevented**

1. Creating, accepting, expiring and cancelling an offer lock the same rows in the same order: job, then offer, then rider. Only one of them can win, and they cannot deadlock.
2. The rider's slot is reserved with the offer, not on accept. A rider with one free slot can never hold two offers for it.
3. The database refuses mistakes even if the code has a bug:
   - `uq_offer_pending_order`: one open offer per order
   - `uq_assignment_active_order`: one active assignment per order
   - `CHECK (used_slots <= capacity)`: no rider over capacity
4. Every minute `SlotAudit` compares the slot counters with the real offers and assignments, and logs any difference.

**What happens when a rider accepts late.** The deadline is checked with the database clock, inside the transaction that holds the locks. A late accept always gets `410 Offer expired`, whether the expiry worker (every 500 ms) or the rider's own request noticed it first. The slot is released and the order goes to the next rider. Accepting the same offer twice in time returns the same `200`.

**No rider found.** The job is tried again after 2 seconds, then a little later each time, up to 30 seconds. When a rider becomes free, orders waiting nearby are tried at once.

**Surge and batching.** When an area has more waiting orders than free riders, the search widens to 15 km. When a rider becomes free, the nearby order that waited longest searches first. Otherwise each waiting order retries on its own timer, so a newer one can sometimes find a rider earlier. A rider who has not collected their first order yet can get a second one if both pickups are within 500 m, both drop-offs within 1.5 km, and neither customer's food travels over 2 km extra.

## Rider locations at scale

A ping does one Redis Lua script and no PostgreSQL write. The script updates the position (`GEOADD`), the time last seen (`ZADD`) and the exact coordinates, then publishes them for tracking. It runs as one step, so a rider is never half updated, and an older ping cannot replace a newer one.

- **Known riders:** a rider's first ping checks PostgreSQL once to see that they are approved. The answer is remembered, because riders are never deleted.
- **Offline:** search ignores anyone not seen for 60 seconds, and a job removes them from the map every 10 seconds.
- **Cost:** memory depends on the number of riders, not on the number of pings. 100 riders pinging every 5 seconds is only 20 small writes per second.

**To grow further:** run more `dispatch` instances, which already works because they share no state that must match. After that, split the GEO key by city so each city can live on its own Redis node, and publish locations per city so tracking only receives what it needs.

## Live tracking and ETA

`GET /api/orders/{id}/track` is a Server-Sent Events stream. It starts with a `snapshot`, then sends an `update` when the status or location changes.

- Locations are collected and sent every 250 ms. One database query covers all riders in that moment, and none is made when nobody is watching.
- **ETA** = distance × 1.4 (roads are not straight) ÷ 20 km/h + 2 minutes. Before pickup, the route goes through the restaurant. It is recalculated with each location, and the numbers can be changed in `.env`.
- A location older than 60 seconds is marked stale and gives no ETA, instead of a wrong one.

## Payments

`POST /api/payments/webhook` checks, in this order:

1. The signature: HMAC-SHA256 of `<t>.<raw body>`, compared in constant time.
2. The time: more than 5 minutes old or in the future is refused.
3. The event id: the same event again returns `200` and changes nothing. The same id with a different body returns `409`.
4. The order and amount: a wrong amount returns `422`.

The payment is saved first and applied to the order through an event, so a restart in between cannot lose it.

## AI support

Gemini can only read data, through four tools: `getOrderDetails`, `getRiderLocation`, `getOrderETA` and `classifyDelayReason`. Each tool checks that the person asking may see the order.

- **Checked answers:** `AnswerGuard` compares the answer with the real order. If it claims a wrong status or invents a time, it is replaced by an answer built from the data.
- **Always an answer:** the same happens if Gemini is slow, down, or has no key.
- **Delay reason:** plain rules decide it, not the model, so operations get the same result every time. The reasons are `AWAITING_PAYMENT`, `AWAITING_RESTAURANT`, `AWAITING_RIDER`, `RIDER_TO_RESTAURANT`, `IN_TRANSIT` and `LOCATION_STALE`.

## Data model

Each service owns its database. Ids from another service are stored as plain text without a foreign key.

### order_db

```mermaid
erDiagram
    restaurant ||--o{ menu_item : lists
    restaurant ||--o{ orders : receives
    restaurant ||--o{ review : has
    orders ||--|{ order_item : contains
    orders ||--o| request_key : "created by"
    orders ||--o{ payment_application : "paid by"
    orders ||--o{ order_audit : "history"
    orders ||--o| review : "reviewed in"
    orders {
        text id PK
        text customer_id
        text restaurant_id FK
        text status
        bigint total
        text payment_state
        text assigned_rider_id
        bigint version
    }
    request_key {
        text principal_id PK
        text key PK
        text request_hash
        text order_id FK
    }
```

### dispatch_db

```mermaid
erDiagram
    dispatch_job ||--o{ offer : "offered as"
    dispatch_job ||--o{ assignment : "assigned as"
    rider ||--o{ offer : gets
    rider ||--o{ assignment : delivers
    offer ||--o| assignment : becomes
    dispatch_job {
        text order_id PK
        text status
        int search_round
        timestamptz next_attempt_at
    }
    offer {
        text id PK
        text order_id FK
        text rider_id FK
        text status
        timestamptz expires_at
    }
    assignment {
        text id PK
        text order_id FK
        text rider_id FK
        text offer_id FK
        text status
    }
    rider {
        text id PK
        int capacity
        int used_slots
    }
```

### Other databases

| Database | Main tables |
| --- | --- |
| `auth_db` | `account` (one per email), `identity` (one per role), `partner_application` (admin approval), `google_login`, `eval_batch`, `eval_actor` |
| `payment_db` | `webhook_event` (one per provider event), `payment` |
| `tracking_db` | `tracking_order` (what the live screen needs), `tracking_event` |

The services that publish events also have an `outbox`, and the ones that consume them an `inbox`.

**Redis**

| Key | Content |
| --- | --- |
| `geo:riders` | Position of every online rider |
| `rider:last_seen` | Time of each rider's last ping |
| `rider:loc:{id}` | Exact coordinates, removed after 2 minutes without a ping |
| `loc:updates` | Pub/sub channel from dispatch to tracking |

## Security

- **Tokens:** only `auth` holds the private keys that sign tokens (RS256). The gateway and the services have the public keys and check every token. Calls between services use separate tokens with a separate key.
- **Ownership:** each service checks that the order, offer or menu belongs to the caller. A valid token alone is not enough.
- **Passwords** are stored with BCrypt. The admin login is off until `ADMIN_PASSWORD` is set.
- **View-only admin:** its token carries `read_only`. The gateway refuses every request that is not a `GET`, so new endpoints are covered without extra code. Its password is public, so it sees emails and addresses only partly.
- **Test hooks:** `/api/eval/actors` returns `404` unless `EVAL_ENABLED=true`. The view-only admin and the sample data need `DEMO_DATA_ENABLED=true`.
- **Rate limits** are per user, or per IP before login. Webhooks are not limited, so a payment is never refused for being one too many.

## Trade-offs

| Choice | Why | What it costs |
| --- | --- | --- |
| Separate services, one Compose file | Dispatch and tracking carry the load and can be scaled alone, and a failure stays in one place | More memory and more moving parts than one application |
| PostgreSQL locks for assignment, not a Redis lock | The lock, the slot and the assignment commit together, and constraints back them up | Offers for the same rider wait for each other for a few milliseconds |
| Slot reserved when the offer is made | A rider never sees an order they cannot take | A rider who ignores an offer blocks one slot for 30 seconds |
| One rider asked at a time | Nearest rider first, and nobody races for an order | An ignored offer delays the order by 30 seconds |
| SSE, not WebSocket | Tracking only goes from server to client, and SSE is plain HTTP | Riders send their location with normal requests |
| Locations only in Redis | Fast, and only the latest one matters | After a Redis restart, riders are missing until their next ping. There is no location history |
| Redis pub/sub for locations | Cheap, and the next ping arrives seconds later | A missed update is not sent again |
| ETA from straight-line distance | No map provider, key or cost | Less exact than real roads and traffic |
| Rate limiting lets requests through if Redis is down | The API stays up | No limits during that time |
| Small helper classes copied into each service | Each service builds and changes alone, without a shared library | A fix must be made in every copy |
| One server | Enough for the required load, and simple to run | The server is a single point of failure. Backups are made every day |
