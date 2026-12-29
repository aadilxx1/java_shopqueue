package com.aadil.shopqueue.catalog;

import java.util.UUID;

/** One product and how many of it, as asked for by an order. */
public record StockLine(UUID productId, int quantity) {
}
