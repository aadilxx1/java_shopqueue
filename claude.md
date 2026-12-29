# Job Queue — project rules

Database-backed job queue (Java 21, Spring Boot 3, Hibernate 6, PostgreSQL).
Built as a monolith first, designed to split into microservices later.

Domain: an online store's order pipeline. Placing an order enqueues jobs
(CHARGE_PAYMENT, SEND_ORDER_EMAIL, GENERATE_INVOICE_PDF, NOTIFY_WAREHOUSE).
External services (payment gateway, email) are stubs that can fail on purpose.

Base package: com.aadil.shopqueue

## Architecture rules
- Package by feature: job/, worker/, client/, catalog/, order/, security/, common/
- worker/ must NEVER import from job/. Workers use JobQueueClient only.
- client/ must NEVER import from job/. It has its own DTOs (NewJob, QueuedJob)
  so it can be extracted into a separate library later.
- order/ must NEVER import from job/; it enqueues via JobQueueClient.
  job/ must NEVER import from order/ — the queue stays domain-agnostic.
- worker/ and client/ must NEVER import from order/ or security/. common/ imports no
  feature package. job/ never imports security/; order/ and security/ don't import
  each other (order/ reads the caller from the JWT's claims).
- catalog/ imports no other feature; order/ may call catalog's InventoryService.
- order_items is the source of truth for what an order bought (unit price fixed at
  purchase). orders.product_id/quantity are deprecated, kept only for one-line orders.
- Writes are hand-written native SQL, EXCEPT catalog's Product: it's written through
  JPA so @Version gives optimistic locking. Stock changes run in OptimisticRetry
  (fresh transaction per attempt); reserve/release are idempotent per order via
  stock_reservations.
- Security: customers use JWT bearer tokens; /api/jobs/** needs the X-Service-Token
  shared secret; /api/admin/** needs ADMIN. New endpoints must be added to
  SecurityConfiguration explicitly: anything unlisted is denied.
- Package rules are enforced by ArchitectureTest (ArchUnit).
- Controller → Service → Repository. No business logic in controllers.
- Schema changes only via Flyway migrations. ddl-auto is `validate`.
- Job claiming uses FOR UPDATE SKIP LOCKED. Complete/fail/heartbeat are
  fenced by locked_by = workerId.
- Payment first: placing an order enqueues only CHARGE_PAYMENT; its handler
  enqueues the other three jobs once the charge succeeds.
- Job handlers live in order/ and implement worker.JobHandler. Delivery is
  at-least-once, so every handler must be safe to re-run (idempotency keys,
  guarded UPDATEs). Never hold a DB transaction across a JobQueueClient call.

## Code conventions
- DTOs are Java records. Never return entities from controllers.
- Constructor injection only, no field @Autowired.
- Every new feature gets tests. Integration tests extend PostgresIntegrationTest.

## Commands
- Build and test: ./mvnw clean verify
- Run locally: docker compose up -d postgres && ./mvnw spring-boot:run -Dspring-boot.run.profiles=local