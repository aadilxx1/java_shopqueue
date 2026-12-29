package com.aadil.shopqueue.catalog;

import java.util.List;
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
     * Enough attempts that a buyer is never wrongly turned away: each lost race means
     * someone else's stock change committed, so with fewer units in stock than this, a
     * buyer runs out of rivals (or of stock) before running out of attempts.
     */
    public static final int MAX_ATTEMPTS = 10;

    private final ProductRepository products;
    private final StockReservationRepository reservations;

    public InventoryService(ProductRepository products, StockReservationRepository reservations) {
        this.products = products;
        this.reservations = reservations;
    }

    /**
     * Price and availability right now, without holding anything. Lets callers reject a
     * doomed order before doing anything expensive; {@link #reserve} re-checks for real.
     *
     * @throws ProductNotFoundException missing or archived
     * @throws OutOfStockException      not enough left
     */
    @Transactional(readOnly = true)
    public StockReservationResult quote(UUID productId, int quantity) {
        Product product = activeProduct(productId);
        if (quantity > product.getStock()) {
            throw new OutOfStockException(productId, quantity, product.getStock());
        }
        return new StockReservationResult(productId, quantity, product.getPriceCents());
    }

    /**
     * Takes {@code quantity} units for this order. Calling it again for the same order
     * takes nothing more and returns the original reservation.
     *
     * @throws ProductNotFoundException missing or archived
     * @throws OutOfStockException      not enough left (nothing is changed)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public StockReservationResult reserve(UUID orderId, UUID productId, int quantity) {
        Product product = activeProduct(productId);
        if (reservations.insertUnlessExists(orderId, productId, quantity) == 0) {
            StockReservation existing = reservations.findById(orderId).orElseThrow();
            return new StockReservationResult(existing.getProductId(), existing.getQuantity(), product.getPriceCents());
        }
        product.take(quantity);
        products.saveAndFlush(product); // UPDATE ... WHERE version = ?: a concurrent change makes this throw
        return new StockReservationResult(productId, quantity, product.getPriceCents());
    }

    /**
     * Gives the order's stock back, at most once however often it's called.
     *
     * @return true if stock was returned by this call
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean release(UUID orderId) {
        List<StockReservation> released = reservations.markReleased(orderId);
        if (released.isEmpty()) {
            return false; // no reservation (an amount-only order) or already released
        }
        StockReservation reservation = released.getFirst();
        Product product = products.findById(reservation.getProductId()).orElseThrow();
        product.putBack(reservation.getQuantity());
        products.saveAndFlush(product);
        return true;
    }

    private Product activeProduct(UUID productId) {
        return products.findById(productId)
                .filter(Product::isActive)
                .orElseThrow(() -> new ProductNotFoundException(productId));
    }
}
