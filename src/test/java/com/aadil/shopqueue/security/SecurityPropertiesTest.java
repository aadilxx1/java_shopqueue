package com.aadil.shopqueue.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** The app must refuse to start with missing or weak secrets. */
class SecurityPropertiesTest {

    private static final String SECRET = "a".repeat(32);

    @Test
    void validSettingsAreAccepted() {
        var properties = new SecurityProperties(jwt(SECRET), SECRET, null);

        assertThat(properties.admin().configured()).isFalse();
    }

    @Test
    void missingOrShortJwtSecretIsRejected() {
        assertThatThrownBy(() -> new SecurityProperties(jwt(null), SECRET, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SHOPQUEUE_SECURITY_JWT_SECRET");
        assertThatThrownBy(() -> new SecurityProperties(jwt("a".repeat(31)), SECRET, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingOrShortServiceTokenIsRejected() {
        assertThatThrownBy(() -> new SecurityProperties(jwt(SECRET), null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SHOPQUEUE_SECURITY_SERVICE_TOKEN");
        assertThatThrownBy(() -> new SecurityProperties(jwt(SECRET), "short", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void adminNeedsBothEmailAndPassword() {
        assertThat(new SecurityProperties.Admin("admin@x.test", null).configured()).isFalse();
        assertThat(new SecurityProperties.Admin("admin@x.test", "pw-123456").configured()).isTrue();
    }

    private static SecurityProperties.Jwt jwt(String secret) {
        return new SecurityProperties.Jwt(secret, Duration.ofHours(1), "shopqueue");
    }
}
