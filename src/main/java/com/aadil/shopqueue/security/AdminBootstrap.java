package com.aadil.shopqueue.security;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Creates the admin account from {@code shopqueue.security.admin.email/password} at startup,
 * if both are set and no account has that email. Registration can only create customers,
 * so this is the only way an ADMIN comes to exist.
 */
@Component
class AdminBootstrap implements ApplicationRunner {

    private final AuthService auth;
    private final SecurityProperties properties;

    AdminBootstrap(AuthService auth, SecurityProperties properties) {
        this.auth = auth;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        SecurityProperties.Admin admin = properties.admin();
        if (admin.configured()) {
            auth.ensureAdmin(admin.email(), admin.password());
        }
    }
}
