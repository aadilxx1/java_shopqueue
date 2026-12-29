package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.aadil.shopqueue.PostgresIntegrationTest;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V7 turns existing single-product orders into one-line orders. The app's own schema is
 * always migrated while empty, so this builds a scratch schema up to V6, adds an old-style
 * order, then upgrades it to V7 and checks the data came across.
 */
class OrderItemsMigrationTest extends PostgresIntegrationTest {

    private static final String SCHEMA = "v7_migration_check";

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;

    @Autowired
    OrderItemsMigrationTest(DataSource dataSource, JdbcTemplate jdbc) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
    }

    @AfterEach
    void dropScratchSchema() {
        jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }

    @Test
    void existingProductOrdersBecomeOneLineOrders() {
        migrateTo("6");
        UUID productOrder = UUID.randomUUID();
        UUID amountOrder = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        jdbc.update("INSERT INTO " + SCHEMA + ".orders (id, customer_email, amount_cents, product_id, quantity) "
                + "VALUES (?, 'ada@example.com', 10497, ?, 3)", productOrder, product);
        jdbc.update("INSERT INTO " + SCHEMA + ".orders (id, customer_email, amount_cents) "
                + "VALUES (?, 'ada@example.com', 1999)", amountOrder);

        migrateTo("7");

        Map<String, Object> line = jdbc.queryForMap("SELECT * FROM " + SCHEMA + ".order_items WHERE order_id = ?",
                productOrder);
        assertThat(line.get("line_no")).isEqualTo(1);
        assertThat(line.get("product_id")).isEqualTo(product);
        assertThat(line.get("quantity")).isEqualTo(3);
        assertThat(line.get("unit_price_cents")).isEqualTo(3499L);
        assertThat(line.get("line_total_cents")).as("the line adds back up to the order").isEqualTo(10497L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + SCHEMA + ".order_items WHERE order_id = ?",
                Long.class, amountOrder)).as("amount-only orders get no lines").isZero();
    }

    private void migrateTo(String version) {
        Flyway.configure()
                .dataSource(dataSource)
                .schemas(SCHEMA)
                .locations("classpath:db/migration")
                .target(version)
                .load()
                .migrate();
    }
}
