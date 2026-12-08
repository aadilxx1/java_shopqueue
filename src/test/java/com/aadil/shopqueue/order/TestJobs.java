package com.aadil.shopqueue.order;

import com.aadil.shopqueue.client.QueuedJob;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.UUID;

/** Builds the QueuedJob a worker would hand to a handler. */
final class TestJobs {

    private TestJobs() {
    }

    static QueuedJob forOrder(String type, UUID orderId) {
        return forOrder(type, orderId, 1, 5);
    }

    static QueuedJob forOrder(String type, UUID orderId, int attempt, int maxAttempts) {
        var payload = JsonNodeFactory.instance.objectNode().put("orderId", orderId.toString());
        Instant now = Instant.now();
        return new QueuedJob(UUID.randomUUID(), type, payload, QueuedJob.Status.RUNNING,
                OrderJobs.idempotencyKey(type, orderId), attempt, maxAttempts, now, "test-worker", now, null, now, now);
    }
}
