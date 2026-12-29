package com.aadil.shopqueue.order;

import java.util.UUID;

/** @param unitPriceCents the price when the order was placed, not today's */
public record OrderItemResponse(UUID productId, int quantity, long unitPriceCents, long lineTotalCents) {

    static OrderItemResponse from(OrderItem item) {
        return new OrderItemResponse(item.getProductId(), item.getQuantity(), item.getUnitPriceCents(),
                item.getLineTotalCents());
    }
}
