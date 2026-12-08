package com.aadil.shopqueue.order.payment;

/** The card processor. Only a stub exists today ({@link StubPaymentGateway}). */
public interface PaymentGateway {

    /**
     * Charges once per idempotency key: repeating a key returns the original payment id
     * without charging again, which is what makes retrying CHARGE_PAYMENT safe.
     *
     * @return the gateway's payment id
     * @throws PaymentDeclinedException    the charge was refused; retrying won't help
     * @throws PaymentUnavailableException the gateway couldn't be reached; retry later
     */
    String charge(String idempotencyKey, long amountCents);
}
