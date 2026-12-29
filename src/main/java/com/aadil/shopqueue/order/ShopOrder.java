package com.aadil.shopqueue.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * Read model of a row in {@code orders} (named ShopOrder because ORDER is an SQL keyword).
 * Like job/'s Job, it's {@link Immutable}: every change is a single guarded SQL
 * statement in {@link OrderRepository}, so concurrent handlers can't clobber each other.
 */
@Entity
@Immutable
@Table(name = "orders")
public class ShopOrder {

    @Id
    private UUID id;

    /** Null only for orders placed before customer accounts existed (V5). */
    @Column(name = "customer_id")
    private UUID customerId;

    @Column(name = "customer_email")
    private String customerEmail;

    @Column(name = "amount_cents")
    private long amountCents;

    /** Null for orders placed by amount only. */
    @Column(name = "product_id")
    private UUID productId;

    private Integer quantity;

    @Enumerated(EnumType.STRING)
    private OrderStatus status;

    @Column(name = "payment_id")
    private String paymentId;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "invoice_number")
    private String invoiceNumber;

    @Column(name = "email_sent_at")
    private Instant emailSentAt;

    @Column(name = "invoice_generated_at")
    private Instant invoiceGeneratedAt;

    @Column(name = "warehouse_notified_at")
    private Instant warehouseNotifiedAt;

    @Column(name = "idempotency_key")
    private String idempotencyKey;

    @Column(name = "redrive_count")
    private int redriveCount;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    protected ShopOrder() {
        // for Hibernate
    }

    public UUID getId() { return id; }
    public UUID getCustomerId() { return customerId; }
    public String getCustomerEmail() { return customerEmail; }
    public long getAmountCents() { return amountCents; }
    public UUID getProductId() { return productId; }
    public Integer getQuantity() { return quantity; }
    public OrderStatus getStatus() { return status; }
    public String getPaymentId() { return paymentId; }
    public String getFailureReason() { return failureReason; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public Instant getEmailSentAt() { return emailSentAt; }
    public Instant getInvoiceGeneratedAt() { return invoiceGeneratedAt; }
    public Instant getWarehouseNotifiedAt() { return warehouseNotifiedAt; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public int getRedriveCount() { return redriveCount; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
