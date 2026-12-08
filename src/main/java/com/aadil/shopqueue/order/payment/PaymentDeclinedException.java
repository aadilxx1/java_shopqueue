package com.aadil.shopqueue.order.payment;

/** Permanent: the card was refused. Retrying the same charge won't change the answer. */
public class PaymentDeclinedException extends RuntimeException {

    public PaymentDeclinedException(String message) {
        super(message);
    }
}
