package com.aadil.shopqueue.catalog;

import java.util.UUID;

/** What {@link InventoryService#reserve} held for an order, priced at the time of reserving. */
public record StockReservationResult(UUID productId, int quantity, long unitPriceCents) {

    public long totalCents() {
        return Math.multiplyExact(unitPriceCents, (long) quantity);
    }
}
