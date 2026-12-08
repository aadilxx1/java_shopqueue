package com.aadil.shopqueue.order;

import com.aadil.shopqueue.client.QueuedJob;
import com.aadil.shopqueue.order.payment.PaymentDeclinedException;
import com.aadil.shopqueue.order.payment.PaymentGateway;
import com.aadil.shopqueue.worker.JobHandler;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Charges the order, then enqueues the email, invoice and warehouse jobs. Nothing
 * else happens for an order until this succeeds, so a declined card never gets a
 * confirmation email.
 *
 * <p>Safe to re-run: the gateway dedupes on {@link OrderJobs#paymentKey}, and a run
 * that finds the order already PAID just makes sure the follow-ups exist.
 */
@Component
class ChargePaymentHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(ChargePaymentHandler.class);

    private final OrderService orders;
    private final PaymentGateway gateway;

    ChargePaymentHandler(OrderService orders, PaymentGateway gateway) {
        this.orders = orders;
        this.gateway = gateway;
    }

    @Override
    public String type() {
        return OrderJobs.CHARGE_PAYMENT;
    }

    @Override
    public void handle(QueuedJob job) {
        UUID orderId = OrderJobs.orderId(job);
        ShopOrder order = orders.require(orderId);

        switch (order.getStatus()) {
            case PAYMENT_FAILED -> {
                return; // already decided
            }
            case PAID, FULFILLED -> {
                // An earlier run charged and marked it paid but didn't finish enqueueing.
                orders.enqueueFollowUps(orderId);
                return;
            }
            case PLACED -> {
                // charge below
            }
        }

        String paymentId;
        try {
            paymentId = gateway.charge(OrderJobs.paymentKey(orderId), order.getAmountCents());
        } catch (PaymentDeclinedException e) {
            // Permanent: record it and complete the job, since retrying can't help.
            log.info("Order {} payment declined: {}", orderId, e.getMessage());
            orders.markPaymentFailed(orderId, e.getMessage());
            return;
        } catch (RuntimeException e) {
            if (job.attempts() >= job.maxAttempts()) {
                orders.markPaymentFailed(orderId,
                        "Gave up after " + job.attempts() + " attempts: " + e.getMessage());
            }
            throw e; // transient: let the queue retry with backoff
        }

        orders.markPaid(orderId, paymentId);
        orders.enqueueFollowUps(orderId);
    }
}
