-- Orders get line items. Each line keeps the unit price at the time of purchase, so a
-- later price change never alters an order that was already placed. The order's
-- amount_cents is the sum of its lines, computed by the server (never sent by clients).
CREATE TABLE order_items (
    order_id          UUID   NOT NULL REFERENCES orders (id),
    line_no           INT    NOT NULL,
    product_id        UUID   NOT NULL,
    quantity          INT    NOT NULL,
    unit_price_cents  BIGINT NOT NULL,
    line_total_cents  BIGINT GENERATED ALWAYS AS (quantity * unit_price_cents) STORED,

    PRIMARY KEY (order_id, line_no),
    -- One line per product: buy two by raising the quantity, not by listing it twice.
    CONSTRAINT order_items_one_line_per_product UNIQUE (order_id, product_id),
    CONSTRAINT order_items_line_no_positive    CHECK (line_no > 0),
    CONSTRAINT order_items_quantity_positive   CHECK (quantity > 0),
    CONSTRAINT order_items_unit_price_positive CHECK (unit_price_cents > 0)
);

-- Existing single-product orders become one-line orders. Their amount was always
-- price x quantity, so the unit price divides back out exactly.
INSERT INTO order_items (order_id, line_no, product_id, quantity, unit_price_cents)
SELECT id, 1, product_id, quantity, amount_cents / quantity
FROM orders
WHERE product_id IS NOT NULL;

-- orders.product_id / quantity stay for clients that still read them (set for
-- one-line orders only); order_items is now the source of truth.
COMMENT ON COLUMN orders.product_id IS 'Deprecated: set only for one-line orders. Use order_items.';
COMMENT ON COLUMN orders.quantity   IS 'Deprecated: set only for one-line orders. Use order_items.';

-- Stock is reserved per order line now, not per order.
ALTER TABLE stock_reservations DROP CONSTRAINT stock_reservations_pkey;
ALTER TABLE stock_reservations ADD PRIMARY KEY (order_id, product_id);
