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

Place an order, then poll it until it's `FULFILLED` (usually a few seconds; longer if the
stubs fail and the job retries):

```bash
curl -s -X POST localhost:8080/api/orders \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: 6f1c2e9a-demo' \
  -d '{"customerEmail": "ada@example.com", "amountCents": 4250}'

curl -s localhost:8080/api/orders/<id>
```

Watch the logs to see the stubs fail and the jobs retry. Send the same request again with the
same `Idempotency-Key` and you get the original order back (200) instead of a second charge.
An `amountCents` over `1000000` shows a declined card.

## API

| Endpoint | What it does |
|---|---|
| `POST /api/orders` | Place an order. 201 for a new order; 200 if the `Idempotency-Key` matched an existing one; 422 if that key was used for a different order; 503 if the queue is down (nothing is saved). |
| `GET /api/orders/{id}` | The order, its status, and when each step finished. |
| `POST /api/jobs` | Enqueue a job. Optional `idempotencyKey`, `maxAttempts`, `delaySeconds`. |
| `GET /api/jobs/{id}` | A job and its status, attempts and last error. |
| `POST /api/jobs/claim` | A worker claims up to `limit` due jobs of the given types. |
| `POST /api/jobs/{id}/complete` · `/fail` · `/heartbeat` | Worker reports. 409 if this worker no longer holds the job. |
| `GET /api/jobs?status=FAILED&type=…&limit=…` | Admin: list jobs, newest activity first. Both filters optional; `limit` defaults to 50, max 200. |
| `POST /api/jobs/{id}/retry` | Admin: put a `FAILED` job back in the queue with a fresh set of attempts. 409 if the job isn't `FAILED`. |

Errors use RFC 7807 problem details.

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
  key, so a retried request maps to the same order and the same charge job.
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
├── order/    orders table and API, the four job handlers, the sweeper, payment and email stubs
└── common/   shared helpers (failure injection for the stubs)
```

The arrows only point one way. `worker/`, `client/` and `order/` never import `job/`; they talk to
the queue over HTTP through `JobQueueClient`. `job/` never imports `order/`. These rules are
enforced by an [ArchUnit test](src/test/java/com/aadil/shopqueue/ArchitectureTest.java), so splitting
the queue into its own service later mostly means changing `shopqueue.queue-client.base-url`.

## Configuration

All settings have defaults. The `local` profile turns the worker on and makes the stubs flaky.

| Property | Default | Meaning |
|---|---|---|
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

- Concurrency tests: 8 workers claiming 200 jobs, follow-ups racing on the same order, and
  simultaneous requests with one idempotency key.
- An end-to-end test: a real worker runs the whole pipeline while the payment stub fails twice and
  the email stub fails once. The order still ends `FULFILLED`, with exactly one charge and one email.

## Known limitations

- Idempotency keys are global, not per customer, because there's no authentication yet. Clients
  should send UUIDs.
- The invoice "PDF" and the warehouse notification are log-only stand-ins.
- The admin endpoints have no authentication, like the rest of the API.
- Retrying a failed `CHARGE_PAYMENT` job doesn't revive an order that's already `PAYMENT_FAILED`:
  the handler sees the order is finished and does nothing. Retry works for orders still stuck in
  `PLACED` or `PAID`.
