package com.aadil.shopqueue.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param jwt          how customer login tokens are signed
 * @param serviceToken shared secret trusted services (workers, the order service) send in
 *                     {@code X-Service-Token} to call the job queue API
 * @param admin        optional admin account created at startup if it doesn't exist
 */
@ConfigurationProperties("shopqueue.security")
public record SecurityProperties(Jwt jwt, String serviceToken, Admin admin) {

    private static final int MIN_SECRET_BYTES = 32;

    public SecurityProperties {
        if (jwt == null || jwt.secret() == null || jwt.secret().getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("shopqueue.security.jwt.secret must be set and at least "
                    + MIN_SECRET_BYTES + " bytes (env SHOPQUEUE_SECURITY_JWT_SECRET)");
        }
        if (serviceToken == null || serviceToken.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("shopqueue.security.service-token must be set and at least "
                    + MIN_SECRET_BYTES + " bytes (env SHOPQUEUE_SECURITY_SERVICE_TOKEN)");
        }
        if (admin == null) {
            admin = new Admin(null, null);
        }
    }

    /**
     * @param secret HMAC-SHA256 key; at least 32 bytes
     * @param ttl    how long a login token stays valid
     * @param issuer written to and required in every token
     */
    public record Jwt(String secret, @DefaultValue("1h") Duration ttl, @DefaultValue("shopqueue") String issuer) {
    }

    /** Both set, or neither (no admin is created). */
    public record Admin(String email, String password) {

        boolean configured() {
            return email != null && !email.isBlank() && password != null && !password.isBlank();
        }
    }
}
