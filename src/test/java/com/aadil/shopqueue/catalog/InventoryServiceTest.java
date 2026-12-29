package com.aadil.shopqueue.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.aadil.shopqueue.common.OptimisticRetry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Reserving and releasing stock against a real database, including the races. */
class InventoryServiceTest extends PostgresIntegrationTest {

    private final InventoryService inventory;
    private final ProductService products;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    @Autowired
    InventoryServiceTest(InventoryService inventory, ProductService products, JdbcTemplate jdbc,
                         PlatformTransactionManager transactions) {
        this.inventory = inventory;
        this.products = products;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
    }

    @BeforeEach
    void cleanTables() {
        jdbc.update("TRUNCATE stock_reservations, products");
    }

    @Test
    void reserveTakesStockAndPricesTheOrder() {
        UUID product = product(1250, 10);

        StockReservationResult result = reserve(UUID.randomUUID(), product, 3);

        assertThat(result.totalCents()).isEqualTo(3750);
        assertThat(stock(product)).isEqualTo(7);
    }

    @Test
    void reservingAgainForTheSameOrderTakesNothingMore() {
        UUID product = product(1250, 10);
        UUID order = UUID.randomUUID();
        reserve(order, product, 3);

        StockReservationResult again = reserve(order, product, 3);

        assertThat(again.quantity()).isEqualTo(3);
        assertThat(stock(product)).isEqualTo(7);
    }

    @Test
    void outOfStockChangesNothing() {
        UUID product = product(1250, 2);
        UUID order = UUID.randomUUID();

        assertThatThrownBy(() -> reserve(order, product, 3)).isInstanceOf(OutOfStockException.class);

        assertThat(stock(product)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_reservations", Long.class)).isZero();
    }

    @Test
    void archivedProductsCannotBeReserved() {
        UUID product = product(1250, 10);
        products.archive(product);

        assertThatThrownBy(() -> reserve(UUID.randomUUID(), product, 1)).isInstanceOf(ProductNotFoundException.class);
        assertThatThrownBy(() -> inventory.quote(List.of(new StockLine(product, 1)))).isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void releaseGivesStockBackOnce() {
        UUID product = product(1250, 10);
        UUID order = UUID.randomUUID();
        reserve(order, product, 4);

        assertThat(release(order)).isTrue();
        assertThat(release(order)).isFalse();

        assertThat(stock(product)).isEqualTo(10);
        assertThat(jdbc.queryForObject("SELECT status FROM stock_reservations WHERE order_id = ?", String.class, order))
                .isEqualTo("RELEASED");
    }

    @Test
    void releasingAnOrderWithoutAReservationDoesNothing() {
        assertThat(release(UUID.randomUUID())).isFalse();
    }

    @Test
    void reserveAndReleaseNeedTheCallersTransaction() {
        UUID product = product(1250, 10);

        assertThatThrownBy(() -> inventory.reserve(UUID.randomUUID(), product, 1))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    @Test
    void concurrentReleasesOfOneOrderReturnStockOnce() throws Exception {
        UUID product = product(1250, 10);
        UUID order = UUID.randomUUID();
        reserve(order, product, 4);

        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return release(order);
                }));
            }
            start.countDown();
        }

        long released = 0;
        for (Future<Boolean> f : results) {
            released += f.get() ? 1 : 0;
        }
        assertThat(released).isEqualTo(1);
        assertThat(stock(product)).isEqualTo(10);
    }

    // --- helpers ---------------------------------------------------------

    private UUID product(long priceCents, int stock) {
        return products.create(new ProductRequests.Create("Widget", priceCents, stock)).id();
    }

    private StockReservationResult reserve(UUID order, UUID product, int quantity) {
        return OptimisticRetry.run(InventoryService.MAX_ATTEMPTS,
                () -> tx.execute(status -> inventory.reserve(order, product, quantity)));
    }

    private boolean release(UUID order) {
        return OptimisticRetry.run(InventoryService.MAX_ATTEMPTS, () -> tx.execute(status -> inventory.release(order)));
    }

    private int stock(UUID product) {
        return jdbc.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, product);
    }
}
