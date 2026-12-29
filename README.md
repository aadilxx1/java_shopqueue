# shopqueue

A database-backed job queue, plus an online store's order pipeline built on top of it.
Java 21, Spring Boot 3, Hibernate 6 and PostgreSQL.

The queue is a plain `jobs` table in Postgres. It doesn't use Kafka, RabbitMQ or Redis.
The project shows how far one table and careful SQL can take you: workers claim jobs safely,
a crashed worker's jobs are taken back, failed jobs retry with backoff, and every step is
safe to run twice.

It's built as a monolith first and designed to split into separate services later
(see [Package layout](#package-layout)).

## How an order flows

```mermaid
flowchart LR
    C[Client] -->|POST /api/orders| O[OrderService]
    O -->|enqueue CHARGE_PAYMENT| Q[(jobs table)]
    O -->|insert PLACED| D[(orders table)]
    Q -->|claim| W[JobWorker]
    W --> P[ChargePaymentHandler]
    P -->|charge| G{{Payment gateway stub}}
    P -->|PAID| D
    P -->|enqueue 3 follow-ups| Q
    W --> E[SendOrderEmailHandler] --> M{{Email stub}}
    W --> I[GenerateInvoiceHandler]
    W --> H[NotifyWarehouseHandler]
    E & I & H -->|last one sets FULFILLED| D
```

1. `POST /api/orders` saves the order as `PLACED` and enqueues a single job, `CHARGE_PAYMENT`.
2. A worker charges the card. On success the order becomes `PAID`, and three follow-up jobs
   are enqueued: `SEND_ORDER_EMAIL`, `GENERATE_INVOICE_PDF` and `NOTIFY_WAREHOUSE`.
   Nothing else happens until payment succeeds, so a declined card never gets a confirmation email.
3. The three follow-ups run in parallel. Whichever finishes last moves the order to `FULFILLED`.

A declined card moves the order to `PAYMENT_FAILED` straight away. A payment gateway outage is
retried with backoff, and the order becomes `PAYMENT_FAILED` only if the last attempt fails too.

The payment gateway and email sender are stubs that fail on purpose: at random (30% and 20%
in the `local` profile), on demand in tests, and always for amounts over $10,000.

## Run it locally

You need Java 21+ and Docker.

```bash
docker compose up -d postgres
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

The `local` profile sets dev-only secrets and creates an admin account
(`admin@shopqueue.local` / `local-admin-password`). Outside it, the app won't start until you set
`SHOPQUEUE_SECURITY_JWT_SECRET` and `SHOPQUEUE_SECURITY_SERVICE_TOKEN` (32+ bytes each).

Register, log in, then place an order with the token and poll it until it's `FULFILLED`
(usually a few seconds; longer if the stubs fail and the job retries):

```bash
curl -s -X POST localhost:8080/api/auth/register \
  -H 'Content-Type: application/json' \
  -d '{"email": "ada@example.com", "password": "correct-horse-battery"}'

TOKEN=$(curl -s -X POST localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email": "ada@example.com", "password": "correct-horse-battery"}' | jq -r .accessToken)

curl -s -X POST localhost:8080/api/orders \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: 6f1c2e9a-demo' \
  -d '{"amountCents": 4250}'

curl -s localhost:8080/api/orders/<id> -H "Authorization: Bearer $TOKEN"
```

Watch the logs to see the stubs fail and the jobs retry. Send the same request again with the
same `Idempotency-Key` and you get the original order back (200) instead of a second charge.
An `amountCents` over `1000000` shows a declined card.

## API

| Endpoint | Who | What it does |
|---|---|---|
| `POST /api/auth/register` | Anyone | Create a `CUSTOMER` account (`email`, `password` of 8–72 characters). 409 if the email is taken. |
| `POST /api/auth/login` | Anyone | Returns a bearer token (JWT, valid 1 hour). 401 for a wrong email or password, without saying which. |
| `GET /api/products` · `/{id}` | Anyone | The catalog: active products by name, with price and stock. |
| `POST /api/admin/products` | Admin | Create a product (`name`, `priceCents`, `stock`). |
| `PUT /api/admin/products/{id}` | Admin | Update it. Send back the `version` you read; 409 if the product changed since. |
| `DELETE /api/admin/products/{id}` | Admin | Archive it: it leaves the catalog and can't be ordered. |
| `POST /api/orders` | Customer, admin | Place an order with `items: [{productId, quantity}, …]`, priced by the server with the stock reserved for every line, or nothing at all if any line is short. The older forms still work: `productId` + `quantity` (a one-line order) or `amountCents` alone (no items). The email comes from the token. 201 for a new order; 200 if this customer's `Idempotency-Key` matched an existing order; 409 if out of stock; 422 for an unknown product, or a reused key for a different order; 503 if the queue is down (nothing is saved). |
| `GET /api/orders/{id}` | Owner, admin | The order, its `items` (each with the unit price at purchase and the line total), its status, and when each step finished. 404 for someone else's order. |
| `GET /api/admin/jobs?status=FAILED&type=…&limit=…` | Admin | List jobs, newest activity first. Both filters optional; `limit` defaults to 50, max 200. |
| `POST /api/admin/jobs/{id}/retry` | Admin | Put a `FAILED` job back in the queue with a fresh set of attempts. 409 if the job isn't `FAILED`. |
| `POST /api/jobs` | Service | Enqueue a job. Optional `idempotencyKey`, `maxAttempts`, `delaySeconds`. |
| `GET /api/jobs/{id}` | Service | A job and its status, attempts and last error. |
| `POST /api/jobs/claim` | Service | A worker claims up to `limit` due jobs of the given types. |
| `POST /api/jobs/{id}/complete` · `/fail` · `/heartbeat` | Service | Worker reports. 409 if this worker no longer holds the job. |

Errors use RFC 7807 problem details, including 401 (not logged in, or a bad token) and 403
(logged in, but not allowed).

## Security

- **Customers log in with a JWT.** Passwords are hashed with BCrypt. Login returns an HS256 token
  carrying the customer's id, email and role; Spring Security checks the signature, expiry and
  issuer on every request. No sessions or cookies, so there's no CSRF surface.
- **Two roles.** `CUSTOMER` accounts come from registration. The only `ADMIN` is created at startup
  from `shopqueue.security.admin.*`; registration can't make one, and an existing customer is never
  promoted.
- **Orders belong to whoever placed them.** Another customer's order returns 404, not 403, so order
  ids can't be probed. `Idempotency-Key` is scoped per customer: two customers sending the same key
  get two orders.
- **The job queue API is for services, not people.** Workers and the order service send a shared
  secret in `X-Service-Token` (compared in constant time). It's kept separate from customer tokens,
  so no customer or admin login can reach `/api/jobs`, and the queue can later move to its own
  service with only that secret in common.
- **No default secrets.** The app refuses to start without a JWT secret and service token of at
  least 32 bytes.

## Stock and optimistic locking

The job queue and the stock count handle concurrency in opposite ways, on purpose.

- **Jobs lock pessimistically.** A worker locks rows as it claims them (`FOR UPDATE SKIP LOCKED`),
  and everyone else skips them. That suits a queue: there's always other work to take instead.
- **Stock locks optimistically.** Nobody locks anything. Each `Product` has a JPA `@Version`, so
  saving it runs `UPDATE … WHERE id = ? AND version = ?`. If someone else changed the row first,
  no row matches, Hibernate throws, and the order retries the whole transaction with fresh data.
  That suits stock: buyers rarely collide, and when they do, everyone needs that exact row.

The details that keep it exact:

- **Up to 10 attempts.** A buyer only loses a race when a rival's order commits first, so it can
  lose at most as many times as there are rivals who succeed: no more than the units in stock, and
  no more than the other buyers. With fewer than 10 of either, nobody is wrongly refused.
- **Stock for a multi-item order is taken in product-id order,** whatever order the customer
  listed the items in. Each stock update holds its row lock until commit, so two orders taking the
  same products in opposite orders could otherwise deadlock.
- **Reservations, order and line items are saved in one transaction,** so none exists without the
  others. Each line records its unit price at that moment, and the order's amount is the sum of its
  lines, so a later price change never alters an order that was already placed.
- **A `stock_reservations` row per order line** makes stock changes safe to repeat. A retried request
  can't reserve twice, and a re-run job can't release twice.
- **Stock goes back when payment fails,** in the same transaction that marks the order
  `PAYMENT_FAILED`.
- **The database is the last line of defence:** `CHECK (stock >= 0)`.
- **Admins edit with the version they read.** An edit made from a stale copy, say after an order
  took stock, gets a 409 instead of silently putting the stock back.

## How the queue stays correct

- **No job is claimed twice.** Claiming is a single `UPDATE … WHERE id IN (SELECT … FOR UPDATE SKIP LOCKED)`.
  Concurrent workers skip rows another worker is claiming instead of blocking on them or taking them too.
- **Only the worker holding a job can finish it.** Complete, fail and heartbeat all include
  `WHERE locked_by = :workerId`. A worker that lost its job updates 0 rows and gets a 409.
- **Crashed workers don't strand jobs.** Workers heartbeat every 10s. A reaper takes back any
  `RUNNING` job with no heartbeat for 60s and returns it to `PENDING`, or marks it `FAILED` if its
  attempts are used up.
- **Failures back off.** A failed job waits `base × 2^(attempt−1)` before it can run again,
  starting at 5s and capped at 10 minutes. The wait is randomized between 50% and 100% of that
  value, so jobs that failed together don't all retry at the same moment.
- **Duplicate enqueues collapse.** An `idempotencyKey` is unique in the table, so enqueueing the
  same step twice returns the first job.
- **The database refuses impossible states.** Check constraints enforce things like "a job holds a
  lock if and only if it's `RUNNING`" and "a `FULFILLED` order has all three follow-ups done".

## How the order pipeline stays correct

Delivery is **at-least-once**: a job can run again after a crash or a lost lock. So every handler
is safe to run twice.

- **One charge per order.** The gateway dedupes on the order, and a re-run that finds the order
  already `PAID` just makes sure its follow-ups exist.
- **No duplicate orders from retries.** With an `Idempotency-Key`, the order id is derived from the
  customer and the key, so a retried request maps to the same order and the same charge job.
- **Every step is one guarded `UPDATE`.** The follow-ups run concurrently and all update the same
  row, so Postgres serializes them, and exactly one of them sees all three done and sets `FULFILLED`.
- **No database transaction is held across an HTTP call.** `place()` enqueues first and inserts
  second. Holding a transaction open while calling the queue (which is this same app, for now)
  could exhaust the connection pool under load.
- **Stuck orders are re-driven.** A sweeper finds orders sitting in `PLACED` or `PAID` with no
  progress for 10 minutes and enqueues only their missing steps, under fresh job keys. It gives up
  after 3 tries and logs the order for a human.

## Package layout

```
com.aadil.shopqueue
├── job/      the queue: jobs table, REST API, reaper, retry backoff (knows nothing about orders)
├── client/   JobQueueClient over HTTP, with its own DTOs (extractable as a library)
├── worker/   polls the queue, runs JobHandlers, sends heartbeats, shuts down cleanly
├── catalog/  products and stock: catalog API, admin management, reservations (optimistic locking)
├── order/    orders table and API, the four job handlers, the sweeper, payment and email stubs
├── security/ customer accounts, login and JWTs, the service token, who may call what
└── common/   shared helpers (failure injection for the stubs)
```

The arrows only point one way. `worker/`, `client/` and `order/` never import `job/`; they talk to
the queue over HTTP through `JobQueueClient`. `job/` never imports `order/` or `security/`, and
`order/` and `security/` don't import each other (`order/` reads the caller from the token's
claims). `order/` calls `catalog/`'s `InventoryService` directly; `catalog/` imports no other
feature. These rules are
enforced by an [ArchUnit test](src/test/java/com/aadil/shopqueue/ArchitectureTest.java), so splitting
the queue into its own service later mostly means changing `shopqueue.queue-client.base-url`.

## Configuration

All settings have defaults except the two secrets. The `local` profile sets dev-only secrets,
creates an admin, turns the worker on and makes the stubs flaky.

| Property | Default | Meaning |
|---|---|---|
| `shopqueue.security.jwt.secret` | none (required) | HMAC key for login tokens, 32+ bytes. Env: `SHOPQUEUE_SECURITY_JWT_SECRET` |
| `shopqueue.security.jwt.ttl` | `1h` | How long a login token is valid |
| `shopqueue.security.service-token` | none (required) | Shared secret for the job API, 32+ bytes. Env: `SHOPQUEUE_SECURITY_SERVICE_TOKEN` |
| `shopqueue.security.admin.email` / `.password` | unset | Admin account created at startup if both are set |
| `shopqueue.worker.enabled` | `false` | Run a worker in this process |
| `shopqueue.worker.concurrency` | `4` | Most jobs running at once |
| `shopqueue.worker.poll-interval` | `1s` | Wait between polls when idle |
| `shopqueue.worker.heartbeat-interval` | `10s` | Keep well under the reaper timeout |
| `shopqueue.worker.shutdown-timeout` | `30s` | How long shutdown waits for running jobs |
| `shopqueue.queue-client.base-url` | `http://localhost:8080` | Where the queue API lives |
| `shopqueue.reaper.timeout` | `60s` | No heartbeat for this long → job is reclaimed |
| `shopqueue.reaper.interval` | `15s` | How often the reaper runs |
| `shopqueue.retry.base-delay` | `5s` | Wait after the first failure |
| `shopqueue.retry.max-delay` | `10m` | Longest wait between retries |
| `shopqueue.orders.sweeper.stale-after` | `10m` | No progress for this long → order is re-driven |
| `shopqueue.orders.sweeper.max-redrives` | `3` | Then the order is left for a human |
| `shopqueue.stubs.payment.failure-rate` | `0.0` | Chance a charge fails as an outage |
| `shopqueue.stubs.payment.decline-above-cents` | `1000000` | Larger charges are declined |
| `shopqueue.stubs.email.failure-rate` | `0.0` | Chance an email fails to send |

The reaper and the sweeper can each be turned off with `.enabled=false`.

## Tests

```bash
./mvnw clean verify
```

Docker must be running. Integration tests use [Testcontainers](https://testcontainers.com) with a real
PostgreSQL 17, so `SKIP LOCKED`, the constraints and the triggers behave as they do in production.
The suite includes:

- Concurrency tests: 8 workers claiming 200 jobs, follow-ups racing on the same order,
  simultaneous requests with one idempotency key, 8 simultaneous registrations of one email,
  20 customers buying the last 5 units (exactly 5 succeed and stock ends at 0), 8 threads
  releasing the same order's stock (it comes back once), and multi-item orders taking the same two
  products in opposite orders (no deadlock, no overselling).
- Security tests with real tokens: who may call what, and garbage, expired, forged and
  wrong-issuer tokens all refused.
- An end-to-end test: a customer registers and logs in over HTTP, then a real worker runs the
  whole pipeline while the payment stub fails twice and the email stub fails once. A second case
  has an admin create two products over HTTP, and a customer place a multi-item order for them
  and get it `FULFILLED`. The order still ends `FULFILLED`, with exactly one charge and one email.

## Known limitations

- Optimistic locking has a cost on a very hot product: with 10 or more buyers racing for it at once,
  an unlucky one can run out of retries and get a 409 ("try again") while stock remains.
- Stock is released only when payment fails; there's no cancellation yet.
- If stock runs out in the moment between the early check and the reservation, the order is
  refused, but its charge job was already queued. That job never finds the order and ends `FAILED`
  without charging anyone.
- Login tokens can't be revoked before they expire (1 hour), and there are no refresh tokens.
- The service token is one static shared secret; rotating it means restarting with a new value.
- Orders placed before accounts existed (migration V5) have no customer; only admins can see them.
- The invoice "PDF" and the warehouse notification are log-only stand-ins.
- Retrying a failed `CHARGE_PAYMENT` job doesn't revive an order that's already `PAYMENT_FAILED`:
  the handler sees the order is finished and does nothing. Retry works for orders still stuck in
  `PLACED` or `PAID`.
