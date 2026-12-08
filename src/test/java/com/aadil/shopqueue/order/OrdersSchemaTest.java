package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aadil.shopqueue.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** The database itself refuses impossible orders, whatever code path writes them. */
class OrdersSchemaTest extends PostgresIntegrationTest {

    private final JdbcTemplate jdbc;

    @Autowired
    OrdersSchemaTest(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @BeforeEach
    void cleanTable() {
        jdbc.update("TRUNCATE orders");
    }

    @Test
    void newOrderDefaultsToPlaced() {
        UUID id = insert(1999);

        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, id))
                .isEqualTo("PLACED");
    }

    @Test
    void amountMustBePositive() {
        assertThatThrownBy(() -> insert(0)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void unknownStatusIsRejected() {
        UUID id = insert(1999);
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET status = 'SHIPPED' WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void paidOrderNeedsPaymentId() {
        UUID id = insert(1999);
        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET status = 'PAID' WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void fulfilledOrderNeedsAllThreeFollowUps() {
        UUID id = insert(1999);
        jdbc.update("UPDATE orders SET status = 'PAID', payment_id = 'pay_1', "
                + "email_sent_at = now(), invoice_generated_at = now() WHERE id = ?", id);

        assertThatThrownBy(() -> jdbc.update("UPDATE orders SET status = 'FULFILLED' WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void updatedAtMovesOnEveryUpdate() {
        UUID id = insert(1999);
        Timestamp before = jdbc.queryForObject("SELECT updated_at FROM orders WHERE id = ?", Timestamp.class, id);

        jdbc.update("UPDATE orders SET failure_reason = 'x' WHERE id = ?", id);

        Timestamp after = jdbc.queryForObject("SELECT updated_at FROM orders WHERE id = ?", Timestamp.class, id);
        assertThat(after).isAfter(before);
    }

    private UUID insert(long amountCents) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO orders (id, customer_email, amount_cents) VALUES (?, 'ada@example.com', ?)",
                id, amountCents);
        return id;
    }
}
