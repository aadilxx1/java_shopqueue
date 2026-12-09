package com.aadil.shopqueue.order;

import com.aadil.shopqueue.client.NewJob;
import com.aadil.shopqueue.client.QueuedJob;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.List;
import java.util.UUID;

/**
 * The order pipeline's job types and how their jobs are built. Payloads carry only the
 * order id; handlers load the current order, so a retry always sees fresh state.
 */
final class OrderJobs {

    static final String CHARGE_PAYMENT = "CHARGE_PAYMENT";
    static final String SEND_ORDER_EMAIL = "SEND_ORDER_EMAIL";
    static final String GENERATE_INVOICE_PDF = "GENERATE_INVOICE_PDF";
    static final String NOTIFY_WAREHOUSE = "NOTIFY_WAREHOUSE";

    /** Enqueued by the CHARGE_PAYMENT handler once the charge succeeds. */
    static final List<String> AFTER_PAYMENT = List.of(SEND_ORDER_EMAIL, GENERATE_INVOICE_PDF, NOTIFY_WAREHOUSE);

    private OrderJobs() {
    }

    /** Keyed per order and type, so enqueueing the same step twice yields one job. */
    static NewJob forOrder(String type, UUID orderId) {
        var payload = JsonNodeFactory.instance.objectNode().put("orderId", orderId.toString());
        return NewJob.of(type, payload).withIdempotencyKey(idempotencyKey(type, orderId));
    }

    /**
     * A fresh job for a step the sweeper is re-driving. It needs its own key: the
     * original job may have ended FAILED, and reusing its key would just return it.
     */
    static NewJob redrive(String type, UUID orderId, int redrive) {
        var payload = JsonNodeFactory.instance.objectNode().put("orderId", orderId.toString());
        return NewJob.of(type, payload).withIdempotencyKey(idempotencyKey(type, orderId) + "-redrive-" + redrive);
    }

    static String idempotencyKey(String type, UUID orderId) {
        return "order-" + orderId + "-" + type;
    }

    /** What the payment gateway dedupes on: one charge per order, however often the job runs. */
    static String paymentKey(UUID orderId) {
        return "order-" + orderId;
    }

    static UUID orderId(QueuedJob job) {
        String raw = job.payload() == null ? "" : job.payload().path("orderId").asText("");
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Job " + job.id() + " has no valid orderId in its payload", e);
        }
    }
}
