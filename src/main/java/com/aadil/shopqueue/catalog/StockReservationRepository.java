package com.aadil.shopqueue.catalog;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Reservations are the idempotency guard for stock: one row per order, released at most once. */
public interface StockReservationRepository extends JpaRepository<StockReservation, UUID> {

    /** Returns 0 if this order already has a reservation (a retried request): don't take stock again. */
    @Modifying
    @Query(value = """
            INSERT INTO stock_reservations (order_id, product_id, quantity)
            VALUES (:orderId, :productId, :quantity)
            ON CONFLICT (order_id) DO NOTHING
            """, nativeQuery = true)
    int insertUnlessExists(@Param("orderId") UUID orderId,
                           @Param("productId") UUID productId,
                           @Param("quantity") int quantity);

    /**
     * Marks the reservation released and returns it, or nothing if there's none or it was
     * already released. Only the caller that gets a row back may put the stock back.
     */
    @Query(value = """
            UPDATE stock_reservations
            SET status = 'RELEASED', released_at = now()
            WHERE order_id = :orderId AND status = 'RESERVED'
            RETURNING *
            """, nativeQuery = true)
    List<StockReservation> markReleased(@Param("orderId") UUID orderId);
}
