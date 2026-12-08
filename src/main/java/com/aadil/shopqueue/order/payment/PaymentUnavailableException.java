package com.aadil.shopqueue.order.payment;

/** Transient: the gateway timed out or is down. Retrying later may succeed. */
public class PaymentUnavailableException extends RuntimeException {

    public PaymentUnavailableException(String message) {
        super(message);
    }
}
