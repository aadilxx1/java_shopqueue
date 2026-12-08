package com.aadil.shopqueue.order.email;

/** Transient: the mail server was unreachable or refused the message for now. */
public class EmailDeliveryException extends RuntimeException {

    public EmailDeliveryException(String message) {
        super(message);
    }
}
