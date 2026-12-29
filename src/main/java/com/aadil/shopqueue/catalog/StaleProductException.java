package com.aadil.shopqueue.catalog;

import java.util.UUID;

/** The admin edited an old copy: someone (or an order) changed the product since they read it. */
public class StaleProductException extends RuntimeException {

    public StaleProductException(UUID id, long sentVersion, long currentVersion) {
        super("Product " + id + " has changed (you sent version " + sentVersion + ", it is now version "
                + currentVersion + "); reload it and try again");
    }
}
