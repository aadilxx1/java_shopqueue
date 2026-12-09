package com.aadil.shopqueue.order;

/** The Idempotency-Key was already used for an order with a different email or amount. */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException(String key) {
        super("Idempotency-Key '" + key + "' was already used for a different order");
    }
}
