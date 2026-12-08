package com.aadil.shopqueue.order;

import com.aadil.shopqueue.client.JobQueueClient;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OrderService {

    private final OrderRepository orders;
    private final JobQueueClient queue;
    private final TransactionTemplate tx;

    public OrderService(OrderRepository orders, JobQueueClient queue, PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.queue = queue;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * Enqueues the charge job first, then saves the order, with no database
     * transaction held across the HTTP call to the queue. Holding one would pin a pool
     * connection while the queue (this same app, for now) needs another, so a burst of
     * orders could exhaust the pool and deadlock. The outcomes:
     * <ul>
     *   <li>enqueue fails: nothing is saved; the caller gets 503 and can retry.</li>
     *   <li>the job is claimed before the insert commits: it fails with "order not found"
     *       and the retry, after backoff, finds the order.</li>
     *   <li>the insert fails after enqueue: the job never finds the order and ends FAILED
     *       without charging anything.</li>
     * </ul>
     */
    public OrderResponse place(PlaceOrderRequest request) {
        UUID id = UUID.randomUUID();
        queue.enqueue(OrderJobs.forOrder(OrderJobs.CHARGE_PAYMENT, id));
        return tx.execute(status -> {
            orders.insert(id, request.customerEmail(), request.amountCents());
            return OrderResponse.from(orders.findById(id).orElseThrow());
        });
    }

    @Transactional(readOnly = true)
    public OrderResponse get(UUID id) {
        return OrderResponse.from(require(id));
    }

    // --- used by the job handlers ------------------------------------------

    /** @throws OrderNotFoundException so the job fails and is retried (the order may not be committed yet) */
    @Transactional(readOnly = true)
    ShopOrder require(UUID id) {
        return orders.findById(id).orElseThrow(() -> new OrderNotFoundException(id));
    }

    @Transactional
    void markPaid(UUID id, String paymentId) {
        orders.markPaid(id, paymentId);
    }

    @Transactional
    void markPaymentFailed(UUID id, String reason) {
        orders.markPaymentFailed(id, reason);
    }

    /** Safe to call again: idempotency keys make each follow-up a single job. */
    void enqueueFollowUps(UUID id) {
        for (String type : OrderJobs.AFTER_PAYMENT) {
            queue.enqueue(OrderJobs.forOrder(type, id));
        }
    }

    @Transactional
    void recordEmailSent(UUID id) {
        orders.recordEmailSent(id);
    }

    @Transactional
    void recordInvoice(UUID id, String invoiceNumber) {
        orders.recordInvoice(id, invoiceNumber);
    }

    @Transactional
    void recordWarehouseNotified(UUID id) {
        orders.recordWarehouseNotified(id);
    }
}
