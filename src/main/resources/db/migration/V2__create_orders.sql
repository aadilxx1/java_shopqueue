-- Orders placed in the store. Each step of the pipeline runs as a job in the queue
-- (see order/OrderJobs); this table records how far each order has got.
--
-- Lifecycle:
--   PLACED -> PAID            CHARGE_PAYMENT succeeded; email, invoice and warehouse jobs are enqueued
--   PLACED -> PAYMENT_FAILED  card declined, or the gateway kept failing until attempts ran out (terminal)
--   PAID   -> FULFILLED       email sent, invoice generated and warehouse notified (terminal)
--
-- Kept separate from jobs (no foreign keys, own trigger function) so order/ and job/
-- can move to separate databases when they become separate services.
CREATE TABLE orders (
    id                     UUID        PRIMARY KEY,
    customer_email         TEXT        NOT NULL,
    amount_cents           BIGINT      NOT NULL,
    status                 TEXT        NOT NULL DEFAULT 'PLACED',

    payment_id             TEXT,
    failure_reason         TEXT,
    invoice_number         TEXT,

    -- One timestamp per follow-up job; the order is FULFILLED once all three are set.
    email_sent_at          TIMESTAMPTZ,
    invoice_generated_at   TIMESTAMPTZ,
    warehouse_notified_at  TIMESTAMPTZ,

    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT orders_status_valid
        CHECK (status IN ('PLACED', 'PAID', 'PAYMENT_FAILED', 'FULFILLED')),
    CONSTRAINT orders_amount_positive
        CHECK (amount_cents > 0),
    CONSTRAINT orders_email_not_blank
        CHECK (length(trim(customer_email)) > 0),
    -- Paid means we hold the gateway's payment id.
    CONSTRAINT orders_paid_has_payment_id
        CHECK (status NOT IN ('PAID', 'FULFILLED') OR payment_id IS NOT NULL),
    -- Fulfilled means every follow-up actually happened.
    CONSTRAINT orders_fulfilled_is_complete
        CHECK (status <> 'FULFILLED'
               OR (email_sent_at IS NOT NULL
                   AND invoice_generated_at IS NOT NULL
                   AND warehouse_notified_at IS NOT NULL))
);

CREATE FUNCTION orders_set_updated_at() RETURNS trigger AS $$
BEGIN
    NEW.updated_at = now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER orders_set_updated_at
    BEFORE UPDATE ON orders
    FOR EACH ROW EXECUTE FUNCTION orders_set_updated_at();
