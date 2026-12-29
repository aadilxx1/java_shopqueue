package com.aadil.shopqueue.order;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** Read model of a row in {@code order_items}. Lines are written once, with the order, and never change. */
@Entity
@Immutable
@Table(name = "order_items")
public class OrderItem {

    @EmbeddedId
    private Key id;

    @Column(name = "product_id")
    private UUID productId;

    private int quantity;

    @Column(name = "unit_price_cents")
    private long unitPriceCents;

    /** Computed by the database ({@code quantity * unit_price_cents}). */
    @Column(name = "line_total_cents", insertable = false, updatable = false)
    private long lineTotalCents;

    protected OrderItem() {
        // for Hibernate
    }

    public UUID getOrderId() { return id.orderId; }
    public int getLineNo() { return id.lineNo; }
    public UUID getProductId() { return productId; }
    public int getQuantity() { return quantity; }
    public long getUnitPriceCents() { return unitPriceCents; }
    public long getLineTotalCents() { return lineTotalCents; }

    @Embeddable
    public static class Key implements Serializable {

        @Column(name = "order_id")
        private UUID orderId;

        @Column(name = "line_no")
        private int lineNo;

        protected Key() {
            // for Hibernate
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key other && Objects.equals(orderId, other.orderId) && lineNo == other.lineNo;
        }

        @Override
        public int hashCode() {
            return Objects.hash(orderId, lineNo);
        }
    }
}
