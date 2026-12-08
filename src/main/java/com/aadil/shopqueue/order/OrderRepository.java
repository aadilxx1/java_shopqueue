package com.aadil.shopqueue.order;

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

    @Modifying
    @Query(value = """
            INSERT INTO orders (id, customer_email, amount_cents)
            VALUES (:id, :customerEmail, :amountCents)
            """, nativeQuery = true)
    int insert(@Param("id") UUID id,
               @Param("customerEmail") String customerEmail,
               @Param("amountCents") long amountCents);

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
