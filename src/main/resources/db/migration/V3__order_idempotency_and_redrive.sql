-- Client-supplied Idempotency-Key from POST /api/orders. The order id is derived from
-- it, so a retried request maps to the same order and the same charge job.
ALTER TABLE orders ADD COLUMN idempotency_key TEXT UNIQUE;

-- How many times the sweeper has re-enqueued missing steps for a stuck order.
ALTER TABLE orders ADD COLUMN redrive_count INT NOT NULL DEFAULT 0
    CONSTRAINT orders_redrive_count_not_negative CHECK (redrive_count >= 0);

-- Sweeper query: WHERE status IN ('PLACED', 'PAID') AND updated_at < now() - interval.
-- Finished orders drop out of the index.
CREATE INDEX orders_unfinished_idx ON orders (updated_at) WHERE status IN ('PLACED', 'PAID');
