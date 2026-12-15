package com.aadil.shopqueue.security;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final CustomerRepository customers;
    private final PasswordEncoder passwords;
    private final TokenService tokens;
    /** Compared against when the email doesn't exist, so a wrong email takes as long as a wrong password. */
    private final String dummyHash;

    public AuthService(CustomerRepository customers, PasswordEncoder passwords, TokenService tokens) {
        this.customers = customers;
        this.passwords = passwords;
        this.tokens = tokens;
        this.dummyHash = passwords.encode("not-a-real-password");
    }

    /** New accounts are always CUSTOMER; admins only come from config (see AdminBootstrap). */
    @Transactional
    public CustomerResponse register(AuthRequests.Register request) {
        String email = normalize(request.email());
        UUID id = UUID.randomUUID();
        if (customers.insertUnlessEmailTaken(id, email, passwords.encode(request.password()), Role.CUSTOMER.name()) == 0) {
            throw new EmailAlreadyRegisteredException(email);
        }
        return CustomerResponse.from(customers.findById(id).orElseThrow());
    }

    @Transactional(readOnly = true)
    public TokenResponse login(AuthRequests.Login request) {
        Optional<Customer> customer = customers.findByEmail(normalize(request.email()));
        String hash = customer.map(Customer::getPasswordHash).orElse(dummyHash);
        boolean matches = passwords.matches(request.password(), hash);
        if (customer.isEmpty() || !matches) {
            throw new InvalidCredentialsException();
        }
        return tokens.issue(customer.get());
    }

    /** Creates the configured admin if no account has that email yet. Never changes an existing account. */
    @Transactional
    public void ensureAdmin(String email, String password) {
        String normalized = normalize(email);
        int created = customers.insertUnlessEmailTaken(
                UUID.randomUUID(), normalized, passwords.encode(password), Role.ADMIN.name());
        if (created == 1) {
            log.info("Created admin account {}", normalized);
            return;
        }
        customers.findByEmail(normalized)
                .filter(existing -> existing.getRole() != Role.ADMIN)
                .ifPresent(existing -> log.warn(
                        "Configured admin email {} belongs to a {} account; it was not promoted", normalized,
                        existing.getRole()));
    }

    static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
