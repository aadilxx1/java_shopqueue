package com.aadil.shopqueue.order;

import com.aadil.shopqueue.catalog.StockLine;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Body of {@code POST /api/orders}. Exactly one of:
 * <ul>
 *   <li>{@code items}: one or more products with quantities (the normal way);</li>
 *   <li>{@code productId} + {@code quantity}: the single-product form, kept for older clients,
 *       treated as a one-line order;</li>
 *   <li>{@code amountCents}: the original amount-only form, with no products.</li>
 * </ul>
 * Prices always come from the catalog; the customer comes from the login token.
 */
public record PlaceOrderRequest(
        @Valid @Size(min = 1, max = 50) List<@NotNull OrderItemRequest> items,
        UUID productId,
        @Min(1) @Max(100) Integer quantity,
        @Positive @Max(100_000_000) Long amountCents) {

    public static PlaceOrderRequest forItems(List<OrderItemRequest> items) {
        return new PlaceOrderRequest(items, null, null, null);
    }

    public static PlaceOrderRequest forProduct(UUID productId, int quantity) {
        return new PlaceOrderRequest(null, productId, quantity, null);
    }

    public static PlaceOrderRequest forAmount(long amountCents) {
        return new PlaceOrderRequest(null, null, null, amountCents);
    }

    @JsonIgnore
    @AssertTrue(message = "send exactly one of: items, productId with quantity, or amountCents")
    public boolean isOneKindOfOrder() {
        boolean byItems = items != null && productId == null && quantity == null && amountCents == null;
        boolean byProduct = items == null && productId != null && quantity != null && amountCents == null;
        boolean byAmount = items == null && productId == null && quantity == null && amountCents != null;
        return (byItems ? 1 : 0) + (byProduct ? 1 : 0) + (byAmount ? 1 : 0) == 1;
    }

    @JsonIgnore
    @AssertTrue(message = "list each product once; raise its quantity to buy more")
    public boolean isEachProductListedOnce() {
        if (items == null) {
            return true;
        }
        // Null items and missing product ids are reported by their own constraints, not here.
        List<UUID> ids = items.stream().filter(Objects::nonNull).map(OrderItemRequest::productId)
                .filter(Objects::nonNull).toList();
        return ids.stream().distinct().count() == ids.size();
    }

    /** The products ordered, in the customer's order; empty for an amount-only order. */
    @JsonIgnore
    List<StockLine> lines() {
        if (items != null) {
            return items.stream().map(item -> new StockLine(item.productId(), item.quantity())).toList();
        }
        if (productId != null) {
            return List.of(new StockLine(productId, quantity));
        }
        return List.of();
    }
}
