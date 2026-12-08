package com.aadil.shopqueue.order;

import com.aadil.shopqueue.client.QueuedJob;
import com.aadil.shopqueue.order.email.EmailSender;
import com.aadil.shopqueue.worker.JobHandler;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Sends the order confirmation. Skips orders already emailed, so a retry after a
 * successful run doesn't send twice. (If the worker dies between sending and
 * recording, the customer can still get a duplicate: delivery is at-least-once.)
 */
@Component
class SendOrderEmailHandler implements JobHandler {

    private final OrderService orders;
    private final EmailSender email;

    SendOrderEmailHandler(OrderService orders, EmailSender email) {
        this.orders = orders;
        this.email = email;
    }

    @Override
    public String type() {
        return OrderJobs.SEND_ORDER_EMAIL;
    }

    @Override
    public void handle(QueuedJob job) {
        UUID orderId = OrderJobs.orderId(job);
        ShopOrder order = orders.require(orderId);
        if (order.getEmailSentAt() != null) {
            return;
        }
        email.send(order.getCustomerEmail(),
                "Your order " + shortId(orderId) + " is confirmed",
                "Thanks for your order! We charged " + dollars(order.getAmountCents())
                        + " (payment " + order.getPaymentId() + ") and will let you know when it ships.");
        orders.recordEmailSent(orderId);
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 8);
    }

    private static String dollars(long cents) {
        return String.format("$%d.%02d", cents / 100, cents % 100);
    }
}
