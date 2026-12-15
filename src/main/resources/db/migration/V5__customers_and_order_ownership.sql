-- Customer accounts for login (security/). Emails are stored normalized so
-- "Ada@Example.com" and "ada@example.com" can't register twice.
CREATE TABLE customers (
    id             UUID        PRIMARY KEY,
    email          TEXT        NOT NULL UNIQUE,
    password_hash  TEXT        NOT NULL,
    role           TEXT        NOT NULL DEFAULT 'CUSTOMER',
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT customers_role_valid
        CHECK (role IN ('CUSTOMER', 'ADMIN')),
    CONSTRAINT customers_email_normalized
        CHECK (length(email) > 0 AND email = lower(trim(email))),
    -- Only ever a BCrypt hash, never a plain password.
    CONSTRAINT customers_password_is_bcrypt
        CHECK (password_hash ~ '^\$2[aby]?\$\d{2}\$.{53}$')
);

-- Who placed each order. Orders created before V5 have none (only admins can see
-- them); the app sets it on every new order. No foreign key, on purpose: order/ and
-- security/ may end up in separate services with separate databases.
ALTER TABLE orders ADD COLUMN customer_id UUID;

-- Idempotency keys are now scoped per customer: two customers may both send
-- "checkout-1" and get two orders. (V3 made the key globally unique.)
ALTER TABLE orders DROP CONSTRAINT orders_idempotency_key_key;
CREATE UNIQUE INDEX orders_customer_idempotency_key_idx
    ON orders (customer_id, idempotency_key) WHERE idempotency_key IS NOT NULL;

-- "My orders", newest first.
CREATE INDEX orders_customer_created_idx ON orders (customer_id, created_at DESC);
