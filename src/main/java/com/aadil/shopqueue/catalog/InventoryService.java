package com.aadil.shopqueue.catalog;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock for orders. {@link #reserve} and {@link #release} must run inside the caller's
 * transaction, so the stock change commits or rolls back together with the order change.
 * Both can lose an optimistic-locking race ({@code OptimisticLockingFailureException});
 * callers retry in a fresh transaction (see common's OptimisticRetry).
 */
@Service
public class InventoryService {

    /**
     * A buyer only loses a race when a rival's stock change commits, so it can lose at most
     * as many times as there are rivals who succeed: no more than the units in stock, and no
     * more than the other buyers. With fewer than this many of either, nobody is wrongly
     * turned away. Under heavier contention on one product, an unlucky buyer can run out of
     * attempts and get a retryable conflict while stock remains: the known cost of optimistic
     * locking on a hot row.
     */
    public static final int MAX_ATTEMPTS = 10;

    /**
     * Products are always updated in this order. Each stock UPDATE holds its row lock until
     * commit, so two multi-item orders taking the same products in opposite orders could
     * otherwise deadlock.
     */
    private static final Comparator<StockLine> LOCK_ORDER = Comparator.comparing(StockLine::productId);

    private final ProductRepository products;
    private final StockReservationRepository reservations;

    public InventoryService(ProductRepository products, StockReservationRepository reservations) {
        this.products = products;
        this.reservations = reservations;
    }

    /**
     * Prices and availability right now, without holding anything, in the order given.
     * Lets callers reject a doomed order cheaply; {@link #reserve} re-checks for real.
     *
     * @throws ProductNotFoundException a product is missing or archived
     * @throws OutOfStockException      a product doesn't have enough left
     */
    @Transactional(readOnly = true)
    public List<StockReservationResult> quote(List<StockLine> lines) {
        List<StockReservationResult> quotes = new ArrayList<>();
        for (StockLine line : lines) {
            Product product = activeProduct(line.productId());
            if (line.quantity() > product.getStock()) {
                throw new OutOfStockException(line.productId(), line.quantity(), product.getStock());
            }
            quotes.add(new StockReservationResult(line.productId(), line.quantity(), product.getPriceCents()));
        }
        return quotes;
    }

    /**
     * Takes every line's stock for this order, or none of it: if any product is missing or
     * short, the exception rolls back the caller's whole transaction. Calling it again for
     * the same order takes nothing more and returns the original reservation.
     *
     * @return one result per line, in the order given, priced as of now
     * @throws ProductNotFoundException a product is missing or archived
     * @throws OutOfStockException      a product doesn't have enough left
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<StockReservationResult> reserve(UUID orderId, List<StockLine> lines) {
        Map<UUID, StockReservationResult> byProduct = new HashMap<>();
        boolean alreadyReserved = false;
        for (StockLine line : lines.stream().sorted(LOCK_ORDER).toList()) {
            Product product = activeProduct(line.productId());
            if (alreadyReserved || reservations.insertUnlessExists(orderId, line.productId(), line.quantity()) == 0) {
                alreadyReserved = true; // a retried request: the first attempt already took the stock
            } else {
                product.take(line.quantity());
                products.saveAndFlush(product); // UPDATE ... WHERE version = ?: a concurrent change makes this throw
            }
            byProduct.put(line.productId(),
                    new StockReservationResult(line.productId(), line.quantity(), product.getPriceCents()));
        }
        if (alreadyReserved) {
            return existing(orderId);
        }
        return lines.stream().map(line -> byProduct.get(line.productId())).toList();
    }

    /** One-line convenience for {@link #reserve(UUID, List)}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public StockReservationResult reserve(UUID orderId, UUID productId, int quantity) {
        return reserve(orderId, List.of(new StockLine(productId, quantity))).getFirst();
    }

    /**
     * Gives all of the order's stock back, at most once however often it's called.
     *
     * @return true if stock was returned by this call
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean release(UUID orderId) {
        List<StockReservation> released = reservations.markReleased(orderId);
        released.stream()
                .sorted(Comparator.comparing(StockReservation::getProductId))
                .forEach(reservation -> {
                    Product product = products.findById(reservation.getProductId()).orElseThrow();
                    product.putBack(reservation.getQuantity());
                    products.saveAndFlush(product);
                });
        return !released.isEmpty();
    }

    private List<StockReservationResult> existing(UUID orderId) {
        return reservations.findByOrder(orderId).stream()
                .map(r -> new StockReservationResult(r.getProductId(), r.getQuantity(),
                        products.findById(r.getProductId()).map(Product::getPriceCents).orElse(0L)))
                .toList();
    }

    private Product activeProduct(UUID productId) {
        return products.findById(productId)
                .filter(Product::isActive)
                .orElseThrow(() -> new ProductNotFoundException(productId));
    }
}
