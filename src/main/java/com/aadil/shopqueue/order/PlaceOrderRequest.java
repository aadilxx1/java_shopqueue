package com.aadil.shopqueue.order;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Body of {@code POST /api/orders}. */
public record PlaceOrderRequest(
        @NotBlank @Email @Size(max = 320) String customerEmail,
        @NotNull @Positive @Max(100_000_000) Long amountCents) {
}
