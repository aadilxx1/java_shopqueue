package com.aadil.shopqueue.catalog;

import java.util.UUID;

public class OutOfStockException extends RuntimeException {

    public OutOfStockException(UUID productId, int requested, int available) {
        super("Only " + available + " of product " + productId + " left; " + requested + " requested");
    }
}
