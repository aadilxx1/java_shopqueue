package com.aadil.shopqueue.security;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request bodies for {@link AuthController}. */
public final class AuthRequests {

    private AuthRequests() {
    }

    /** BCrypt only uses the first 72 bytes of a password, so longer ones are refused rather than silently cut. */
    public record Register(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(min = 8, max = 72) String password) {
    }

    public record Login(@NotBlank String email, @NotBlank String password) {
    }
}
