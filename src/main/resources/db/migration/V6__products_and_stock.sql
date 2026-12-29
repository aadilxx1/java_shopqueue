-- Product catalog (catalog/). Stock is guarded by optimistic locking: every write
-- checks and bumps `version` (JPA @Version), so concurrent buyers can't oversell.
-- That's the deliberate contrast with jobs, which use pessimistic FOR UPDATE SKIP LOCKED.
CREATE TABLE products (
    id           UUID        PRIMARY KEY,
    name         TEXT        NOT NULL,
    price_cents  BIGINT      NOT NULL,
    stock        INT         NOT NULL,
    -- Archived products stay in the table (orders refer to them) but can't be bought.
    active       BOOLEAN     NOT NULL DEFAULT true,
    version      BIGINT      NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT products_name_not_blank     CHECK (length(trim(name)) > 0),
    CONSTRAINT products_price_positive     CHECK (price_cents > 0),
    -- The last line of defence against overselling.
    CONSTRAINT products_stock_not_negative CHECK (stock >= 0),
    CONSTRAINT products_version_not_negative CHECK (version >= 0)
);

CREATE INDEX products_active_name_idx ON products (name) WHERE active;

CREATE FUNCTION products_set_updated_at() RETURNS trigger AS $$
BEGIN
    NEW.updated_at = now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER products_set_updated_at
    BEFORE UPDATE ON products
    FOR EACH ROW EXECUTE FUNCTION products_set_updated_at();

-- Stock held for an order. Keyed by order so reserving twice (a retried request) or
-- releasing twice (a re-run job) changes stock only once.
CREATE TABLE stock_reservations (
    order_id     UUID        PRIMARY KEY,
    product_id   UUID        NOT NULL REFERENCES products (id),
    quantity     INT         NOT NULL,
    status       TEXT        NOT NULL DEFAULT 'RESERVED',
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    released_at  TIMESTAMPTZ,

    CONSTRAINT stock_reservations_quantity_positive CHECK (quantity > 0),
    CONSTRAINT stock_reservations_status_valid      CHECK (status IN ('RESERVED', 'RELEASED')),
    CONSTRAINT stock_reservations_released_has_time CHECK ((status = 'RELEASED') = (released_at IS NOT NULL))
);

-- What an order bought. Null for orders placed by amount only (the original API).
-- No foreign key to products, on purpose: order/ and catalog/ may become separate services.
ALTER TABLE orders
    ADD COLUMN product_id UUID,
    ADD COLUMN quantity   INT,
    ADD CONSTRAINT orders_product_and_quantity_together CHECK ((product_id IS NULL) = (quantity IS NULL)),
    ADD CONSTRAINT orders_quantity_positive             CHECK (quantity IS NULL OR quantity > 0);
