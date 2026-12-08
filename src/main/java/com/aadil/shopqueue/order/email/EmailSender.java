package com.aadil.shopqueue.order.email;

/** Outbound email. Only a stub exists today ({@link StubEmailSender}). */
public interface EmailSender {

    /** @throws EmailDeliveryException the mail server couldn't take the message; retry later */
    void send(String to, String subject, String body);
}
