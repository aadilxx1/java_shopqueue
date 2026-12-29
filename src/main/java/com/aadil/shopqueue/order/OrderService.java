package com.aadil.shopqueue.order;

import com.aadil.shopqueue.catalog.InventoryService;
import com.aadil.shopqueue.catalog.StockLine;
import com.aadil.shopqueue.catalog.StockReservationResult;
import com.aadil.shopqueue.client.JobQueueClient;
import com.aadil.shopqueue.common.OptimisticRetry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final JobQueueClient queue;
    private final InventoryService inventory;
    private final TransactionTemplate tx;

    public OrderService(OrderRepository orders, OrderItemRepository items, JobQueueClient queue,
                        InventoryService inventory, PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.items = items;
        this.queue = queue;
        this.inventory = inventory;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** @param created false when an Idempotency-Key matched an existing order */
    public record PlaceResult(OrderResponse order, boolean created) {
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
     *
     * <p>With an idempotency key the order id is derived from the customer and the key, so
     * a retried request gets the same order and the same charge job instead of a second
     * charge, while two customers using the same key still get separate orders.
     *
     * <p>For an order with items, every line's stock is reserved in the same transaction as
     * the order and its lines, so none of them exists without the others; if any product is
     * short, nothing is reserved. Each line records its unit price at that moment and the
     * order's amount is the sum of the lines. Losing an optimistic-locking race on stock
     * retries the whole transaction (see {@link InventoryService#MAX_ATTEMPTS}).
     *
     * @param idempotencyKey optional; null always creates a new order
     * @throws IdempotencyKeyReusedException this customer already used the key for a different order
     * @throws com.aadil.shopqueue.catalog.ProductNotFoundException the product is missing or archived
     * @throws com.aadil.shopqueue.catalog.OutOfStockException      not enough stock
     */
    public PlaceResult place(OrderCaller caller, PlaceOrderRequest request, String idempotencyKey) {
        UUID id = idempotencyKey == null ? UUID.randomUUID() : orderIdFor(caller.customerId(), idempotencyKey);

        if (idempotencyKey != null) {
            Optional<ShopOrder> existing = orders.findById(id);
            if (existing.isPresent()) {
                return replay(existing.get(), request, idempotencyKey);
            }
        }

        List<StockLine> lines = request.lines();
        if (!lines.isEmpty()) {
            // Cheap early check, so an order that can't succeed doesn't leave a charge job behind.
            inventory.quote(lines);
        }

        queue.enqueue(OrderJobs.forOrder(OrderJobs.CHARGE_PAYMENT, id));
        return OptimisticRetry.run(InventoryService.MAX_ATTEMPTS, () -> tx.execute(status -> {
            List<StockReservationResult> priced = lines.isEmpty() ? List.of() : inventory.reserve(id, lines);
            long amountCents = lines.isEmpty()
                    ? request.amountCents()
                    : priced.stream().mapToLong(StockReservationResult::totalCents).reduce(0, Math::addExact);
            // Kept for older clients: one-line orders also fill the deprecated product/quantity columns.
            StockLine single = lines.size() == 1 ? lines.getFirst() : null;
            int inserted = orders.insertUnlessExists(id, caller.customerId(), caller.email(), amountCents,
                    idempotencyKey, single == null ? null : single.productId(), single == null ? null : single.quantity());
            if (inserted == 0) {
                // A concurrent request with the same key won the insert (and the reservation).
                return replay(orders.findById(id).orElseThrow(), request, idempotencyKey);
            }
            for (int i = 0; i < priced.size(); i++) {
                StockReservationResult line = priced.get(i);
                items.insert(id, i + 1, line.productId(), line.quantity(), line.unitPriceCents());
            }
            return new PlaceResult(response(orders.findById(id).orElseThrow()), true);
        }));
    }

    /** Same customer and key always yield the same order id. Name-based (v3) UUID, namespaced to orders. */
    static UUID orderIdFor(UUID customerId, String idempotencyKey) {
        return UUID.nameUUIDFromBytes(("shopqueue-order:" + customerId + ":" + idempotencyKey)
                .getBytes(StandardCharsets.UTF_8));
    }

    private PlaceResult replay(ShopOrder order, PlaceOrderRequest request, String idempotencyKey) {
        // The id already encodes the customer, so only what was ordered can differ.
        List<OrderItem> lines = items.findByOrder(order.getId());
        List<StockLine> ordered = lines.stream().map(l -> new StockLine(l.getProductId(), l.getQuantity())).toList();
        boolean sameOrder = request.lines().isEmpty()
                ? lines.isEmpty() && order.getAmountCents() == request.amountCents()
                : new java.util.HashSet<>(ordered).equals(new java.util.HashSet<>(request.lines()));
        if (!sameOrder) {
            throw new IdempotencyKeyReusedException(idempotencyKey);
        }
        return new PlaceResult(OrderResponse.from(order, lines), false);
    }

    private OrderResponse response(ShopOrder order) {
        return OrderResponse.from(order, items.findByOrder(order.getId()));
    }

    /**
     * @throws OrderNotFoundException also when the order belongs to someone else, so callers
     *                                can't tell which order ids exist
     */
    @Transactional(readOnly = true)
    public OrderResponse get(UUID id, OrderCaller caller) {
        ShopOrder order = require(id);
        if (!caller.canSee(order)) {
            throw new OrderNotFoundException(id);
        }
        return response(order);
    }

    /**
     * Re-enqueues the missing steps of orders stuck in PLACED or PAID, e.g. because the
     * charge job ran out of attempts before the order row existed, or the charge
     * succeeded but the follow-ups couldn't be enqueued. Duplicates of jobs that are
     * still around are harmless: every handler is safe to re-run.
     *
     * @return the ids of the orders that were redriven
     */
    public List<UUID> redriveStale(Duration staleAfter, int maxRedrives, int batchSize) {
        List<ShopOrder> stale = tx.execute(status ->
                orders.claimStale(staleAfter.toMillis() / 1000.0, maxRedrives, batchSize));
        List<UUID> redriven = new ArrayList<>();
        for (ShopOrder order : stale) {
            List<String> steps = missingSteps(order);
            try {
                for (String type : steps) {
                    queue.enqueue(OrderJobs.redrive(type, order.getId(), order.getRedriveCount()));
                }
                redriven.add(order.getId());
                log.warn("Order {} stuck in {}; re-enqueued {} (redrive {}/{})",
                        order.getId(), order.getStatus(), steps, order.getRedriveCount(), maxRedrives);
            } catch (RuntimeException e) {
                // Counted anyway; it'll be picked up again once it's stale again.
                log.error("Order {}: could not re-enqueue {}", order.getId(), steps, e);
            }
            if (order.getRedriveCount() >= maxRedrives) {
                log.error("Order {} has been redriven {} times and is still {}; giving up, needs manual attention",
                        order.getId(), order.getRedriveCount(), order.getStatus());
            }
        }
        return redriven;
    }

    private static List<String> missingSteps(ShopOrder order) {
        if (order.getStatus() == OrderStatus.PLACED) {
            return List.of(OrderJobs.CHARGE_PAYMENT);
        }
        List<String> steps = new ArrayList<>();
        if (order.getEmailSentAt() == null) {
            steps.add(OrderJobs.SEND_ORDER_EMAIL);
        }
        if (order.getInvoiceGeneratedAt() == null) {
            steps.add(OrderJobs.GENERATE_INVOICE_PDF);
        }
        if (order.getWarehouseNotifiedAt() == null) {
            steps.add(OrderJobs.NOTIFY_WAREHOUSE);
        }
        return steps;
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

    /**
     * Records the failure and gives any reserved stock back, in one transaction so neither
     * happens without the other. Safe to repeat: the order and the release each change once.
     */
    void failPayment(UUID id, String reason) {
        OptimisticRetry.run(InventoryService.MAX_ATTEMPTS, () -> tx.execute(status -> {
            orders.markPaymentFailed(id, reason);
            inventory.release(id);
            return null;
        }));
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
