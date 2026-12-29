package com.aadil.shopqueue.catalog;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Request bodies for the admin product endpoints. */
public final class ProductRequests {

    private ProductRequests() {
    }

    public record Create(
            @NotBlank @Size(max = 200) String name,
            @NotNull @Positive @Max(100_000_000) Long priceCents,
            @NotNull @PositiveOrZero @Max(1_000_000) Integer stock) {
    }

    /**
     * @param version the version the admin last read; if the product has changed since,
     *                the update is refused with 409 instead of overwriting someone else's change
     */
    public record Update(
            @NotBlank @Size(max = 200) String name,
            @NotNull @Positive @Max(100_000_000) Long priceCents,
            @NotNull @PositiveOrZero @Max(1_000_000) Integer stock,
            @NotNull @Min(0) Long version) {
    }
}
