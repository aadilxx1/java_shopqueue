package com.aadil.shopqueue.catalog;

import java.util.UUID;

/** Doesn't exist, or is archived and so can't be seen or bought. */
public class ProductNotFoundException extends RuntimeException {

    public ProductNotFoundException(UUID id) {
        super("Product " + id + " not found");
    }
}
