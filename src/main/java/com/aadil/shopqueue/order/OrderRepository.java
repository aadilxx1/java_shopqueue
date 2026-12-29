package com.aadil.shopqueue.order;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Every transition is one guarded UPDATE, so re-running a handler (delivery is
 * at-least-once) is harmless: a step already done matches 0 rows or keeps its first value.
 *
 * <p>The three follow-up steps each set their own timestamp and, in the same statement,
 * flip the order to FULFILLED if the other two are already set. They run concurrently,
 * but all update the same row, so Postgres serializes them and re-evaluates the later
 * statement against the earlier one's result: exactly one of them sees all three set.
 */
public interface OrderRepository extends JpaRepository<ShopOrder, UUID> {

    /** Returns 0 if the order already exists (a retried request with the same idempotency key). */
    @Modifying
    @Query(value = """
            INSERT INTO orders (id, customer_id, customer_email, amount_cents, idempotency_key, product_id, quantity)
            VALUES (:id, :customerId, :customerEmail, :amountCents, CAST(:idempotencyKey AS text),
                    CAST(:productId AS uuid), CAST(:quantity AS integer))
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertUnlessExists(@Param("id") UUID id,
                           @Param("customerId") UUID customerId,
                           @Param("customerEmail") String customerEmail,
                           @Param("amountCents") long amountCents,
                           @Param("idempotencyKey") String idempotencyKey,
                           @Param("productId") UUID productId,
                           @Param("quantity") Integer quantity);

    /**
     * Picks up to {@code limit} orders stuck in PLACED or PAID with no update for
     * {@code staleSeconds}, and counts a redrive on each. Bumping redrive_count also
     * bumps updated_at (trigger), so an order isn't picked again until it's stale again.
     * SKIP LOCKED keeps two sweepers from redriving the same order.
     */
    @Query(value = """
            UPDATE orders
            SET redrive_count = redrive_count + 1
            WHERE id IN (
                SELECT id FROM orders
                WHERE status IN ('PLACED', 'PAID')
                  AND updated_at < now() - make_interval(secs => :staleSeconds)
                  AND redrive_count < :maxRedrives
                ORDER BY updated_at
                LIMIT :limit
                FOR UPDATE SKIP LOCKED
            )
            RETURNING *
            """, nativeQuery = true)
    List<ShopOrder> claimStale(@Param("staleSeconds") double staleSeconds,
                               @Param("maxRedrives") int maxRedrives,
                               @Param("limit") int limit);

    @Modifying
    @Query(value = """
            UPDATE orders
            SET status = 'PAID', payment_id = :paymentId
            WHERE id = :id AND status = 'PLACED'
            """, nativeQuery = true)
    int markPaid(@Param("id") UUID id, @Param("paymentId") String paymentId);

    @Modifying
    @Query(value = """
            UPDATE orders
            SET status = 'PAYMENT_FAILED', failure_reason = left(:reason, 1000)
            WHERE id = :id AND status = 'PLACED'
            """, nativeQuery = true)
    int markPaymentFailed(@Param("id") UUID id, @Param("reason") String reason);

    @Modifying
    @Query(value = """
            UPDATE orders
            SET email_sent_at = coalesce(email_sent_at, now()),
                status = CASE WHEN status = 'PAID'
                                   AND invoice_generated_at IS NOT NULL
                                   AND warehouse_notified_at IS NOT NULL
                              THEN 'FULFILLED' ELSE status END
            WHERE id = :id AND status IN ('PAID', 'FULFILLED')
            """, nativeQuery = true)
    int recordEmailSent(@Param("id") UUID id);

    @Modifying
    @Query(value = """
            UPDATE orders
            SET invoice_number = coalesce(invoice_number, :invoiceNumber),
                invoice_generated_at = coalesce(invoice_generated_at, now()),
                status = CASE WHEN status = 'PAID'
                                   AND email_sent_at IS NOT NULL
                                   AND warehouse_notified_at IS NOT NULL
                              THEN 'FULFILLED' ELSE status END
            WHERE id = :id AND status IN ('PAID', 'FULFILLED')
            """, nativeQuery = true)
    int recordInvoice(@Param("id") UUID id, @Param("invoiceNumber") String invoiceNumber);

    @Modifying
    @Query(value = """
            UPDATE orders
            SET warehouse_notified_at = coalesce(warehouse_notified_at, now()),
                status = CASE WHEN status = 'PAID'
                                   AND email_sent_at IS NOT NULL
                                   AND invoice_generated_at IS NOT NULL
                              THEN 'FULFILLED' ELSE status END
            WHERE id = :id AND status IN ('PAID', 'FULFILLED')
            """, nativeQuery = true)
    int recordWarehouseNotified(@Param("id") UUID id);
}
