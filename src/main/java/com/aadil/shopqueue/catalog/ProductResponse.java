package com.aadil.shopqueue.catalog;

import java.time.Instant;
import java.util.UUID;

/** @param version send this back when updating, to detect concurrent changes */
public record ProductResponse(
        UUID id,
        String name,
        long priceCents,
        int stock,
        boolean active,
        long version,
        Instant createdAt,
        Instant updatedAt) {

    static ProductResponse from(Product product) {
        return new ProductResponse(product.getId(), product.getName(), product.getPriceCents(), product.getStock(),
                product.isActive(), product.getVersion(), product.getCreatedAt(), product.getUpdatedAt());
    }
}
