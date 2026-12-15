package com.aadil.shopqueue.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aadil.shopqueue.PostgresIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Account rules that need a real database: races, and the admin bootstrap. */
class AuthServiceTest extends PostgresIntegrationTest {

    private final AuthService auth;
    private final JdbcTemplate jdbc;

    @Autowired
    AuthServiceTest(AuthService auth, JdbcTemplate jdbc) {
        this.auth = auth;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void removeCustomers() {
        jdbc.update("DELETE FROM customers WHERE email <> ?", ADMIN_EMAIL);
    }

    @Test
    void concurrentRegistrationsOfOneEmailCreateOneAccount() throws Exception {
        int attempts = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CustomerResponse>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(attempts)) {
            for (int i = 0; i < attempts; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return auth.register(new AuthRequests.Register("ada@example.com", "correct-horse-battery"));
                }));
            }
            start.countDown();
        }

        int created = 0;
        int rejected = 0;
        for (Future<CustomerResponse> result : results) {
            try {
                result.get();
                created++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(EmailAlreadyRegisteredException.class);
                rejected++;
            }
        }
        assertThat(created).isEqualTo(1);
        assertThat(rejected).isEqualTo(attempts - 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customers WHERE email = 'ada@example.com'", Long.class))
                .isEqualTo(1);
    }

    @Test
    void adminBootstrapRanAtStartup() {
        assertThat(jdbc.queryForObject("SELECT role FROM customers WHERE email = ?", String.class, ADMIN_EMAIL))
                .isEqualTo("ADMIN");
    }

    @Test
    void ensureAdminIsSafeToRunAgain() {
        auth.ensureAdmin(ADMIN_EMAIL, "a-different-password");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM customers WHERE email = ?", Long.class, ADMIN_EMAIL))
                .isEqualTo(1);
        // The existing admin's password is never overwritten from config.
        auth.login(new AuthRequests.Login(ADMIN_EMAIL, ADMIN_PASSWORD));
    }

    @Test
    void ensureAdminNeverPromotesAnExistingCustomer() {
        auth.register(new AuthRequests.Register("ada@example.com", "correct-horse-battery"));

        auth.ensureAdmin("ada@example.com", "whatever-password");

        assertThat(jdbc.queryForObject("SELECT role FROM customers WHERE email = 'ada@example.com'", String.class))
                .isEqualTo("CUSTOMER");
        assertThatThrownBy(() -> auth.login(new AuthRequests.Login("ada@example.com", "whatever-password")))
                .isInstanceOf(InvalidCredentialsException.class);
    }
}
