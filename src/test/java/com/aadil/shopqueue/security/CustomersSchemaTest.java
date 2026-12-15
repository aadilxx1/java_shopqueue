package com.aadil.shopqueue.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aadil.shopqueue.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** The database itself refuses bad accounts, whatever code path writes them. */
class CustomersSchemaTest extends PostgresIntegrationTest {

    private static final String BCRYPT = "$2a$10$abcdefghijklmnopqrstuuJ1v6p0yQ6Q4kF7E3sJ5o5Yq8B2m6eGa";

    private final JdbcTemplate jdbc;

    @Autowired
    CustomersSchemaTest(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @BeforeEach
    void removeCustomers() {
        jdbc.update("DELETE FROM customers WHERE email <> ?", ADMIN_EMAIL);
    }

    @Test
    void validCustomerIsAccepted() {
        insert("ada@example.com", BCRYPT, "CUSTOMER");
    }

    @Test
    void plainPasswordIsRejected() {
        assertThatThrownBy(() -> insert("ada@example.com", "correct-horse-battery", "CUSTOMER"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void unnormalizedEmailIsRejected() {
        assertThatThrownBy(() -> insert("Ada@Example.com", BCRYPT, "CUSTOMER"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert(" ada@example.com", BCRYPT, "CUSTOMER"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void unknownRoleIsRejected() {
        assertThatThrownBy(() -> insert("ada@example.com", BCRYPT, "SUPERUSER"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void duplicateEmailIsRejected() {
        insert("ada@example.com", BCRYPT, "CUSTOMER");
        assertThatThrownBy(() -> insert("ada@example.com", BCRYPT, "CUSTOMER"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private void insert(String email, String passwordHash, String role) {
        jdbc.update("INSERT INTO customers (id, email, password_hash, role) VALUES (?, ?, ?, ?)",
                UUID.randomUUID(), email, passwordHash, role);
    }
}
