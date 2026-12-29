package com.aadil.shopqueue.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** A reservation is one product within one order. */
@Embeddable
public class StockReservationKey implements Serializable {

    @Column(name = "order_id")
    private UUID orderId;

    @Column(name = "product_id")
    private UUID productId;

    protected StockReservationKey() {
        // for Hibernate
    }

    public UUID getOrderId() { return orderId; }
    public UUID getProductId() { return productId; }

    @Override
    public boolean equals(Object o) {
        return o instanceof StockReservationKey other
                && Objects.equals(orderId, other.orderId) && Objects.equals(productId, other.productId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(orderId, productId);
    }
}
