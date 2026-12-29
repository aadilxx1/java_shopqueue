package com.aadil.shopqueue.order;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import java.util.UUID;

/**
 * Body of {@code POST /api/orders}: either a product and quantity (the server prices it and
 * reserves the stock), or just an amount (the original API, with no product). The customer
 * and their email come from the login token, never from the body.
 */
public record PlaceOrderRequest(
        @Positive @Max(100_000_000) Long amountCents,
        UUID productId,
        @Min(1) @Max(100) Integer quantity) {

    public static PlaceOrderRequest forAmount(long amountCents) {
        return new PlaceOrderRequest(amountCents, null, null);
    }

    public static PlaceOrderRequest forProduct(UUID productId, int quantity) {
        return new PlaceOrderRequest(null, productId, quantity);
    }

    @JsonIgnore
    @AssertTrue(message = "send either amountCents, or productId with quantity, but not both")
    public boolean isOneKindOfOrder() {
        boolean byProduct = productId != null && quantity != null && amountCents == null;
        boolean byAmount = amountCents != null && productId == null && quantity == null;
        return byProduct != byAmount;
    }

    @JsonIgnore
    boolean isForProduct() {
        return productId != null;
    }
}
