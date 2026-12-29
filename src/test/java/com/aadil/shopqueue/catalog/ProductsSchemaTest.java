package com.aadil.shopqueue.catalog;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aadil.shopqueue.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** The database refuses impossible stock states, whatever code path writes them. */
class ProductsSchemaTest extends PostgresIntegrationTest {

    private final JdbcTemplate jdbc;

    @Autowired
    ProductsSchemaTest(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @BeforeEach
    void cleanTables() {
        jdbc.update("TRUNCATE stock_reservations, products");
    }

    @Test
    void stockCanNeverGoNegative() {
        UUID id = product(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE products SET stock = stock - 2 WHERE id = ?", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void priceMustBePositiveAndNameNotBlank() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO products (id, name, price_cents, stock) VALUES (?, 'Kettle', 0, 1)", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO products (id, name, price_cents, stock) VALUES (?, '  ', 100, 1)", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void releasedReservationNeedsAReleaseTimeAndViceVersa() {
        UUID product = product(5);
        UUID order = UUID.randomUUID();
        jdbc.update("INSERT INTO stock_reservations (order_id, product_id, quantity) VALUES (?, ?, 1)", order, product);

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE stock_reservations SET status = 'RELEASED' WHERE order_id = ?", order))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void reservationMustPointAtARealProduct() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO stock_reservations (order_id, product_id, quantity) VALUES (?, ?, 1)",
                UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void orderNeedsProductAndQuantityTogether() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO orders (id, customer_email, amount_cents, product_id)
                VALUES (?, 'ada@example.com', 100, ?)
                """, UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID product(int stock) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, price_cents, stock) VALUES (?, 'Kettle', 3499, ?)", id, stock);
        return id;
    }
}
