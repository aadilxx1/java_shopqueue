package com.aadil.shopqueue.order;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * Body of {@code POST /api/orders}. The customer and their email come from the login
 * token, never from the body, so nobody can place an order as someone else.
 */
public record PlaceOrderRequest(@NotNull @Positive @Max(100_000_000) Long amountCents) {
}
