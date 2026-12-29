package com.aadil.shopqueue.order;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** One line of {@code POST /api/orders}: a product and how many. The price comes from the catalog. */
public record OrderItemRequest(@NotNull UUID productId, @NotNull @Min(1) @Max(100) Integer quantity) {
}
