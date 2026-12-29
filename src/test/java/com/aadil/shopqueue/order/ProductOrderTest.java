package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.aadil.shopqueue.catalog.OutOfStockException;
import com.aadil.shopqueue.catalog.ProductNotFoundException;
import com.aadil.shopqueue.catalog.ProductRequests;
import com.aadil.shopqueue.catalog.ProductService;
import com.aadil.shopqueue.client.JobQueueClient;
import com.aadil.shopqueue.order.payment.StubPaymentGateway;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Ordering products: pricing, reserving stock, overselling races, and stock coming back. */
class ProductOrderTest extends PostgresIntegrationTest {

    @MockitoBean
    JobQueueClient queue;

    private static final OrderCaller ADMIN = new OrderCaller(UUID.randomUUID(), "admin@test.local", true);
    private static final OrderCaller ADA = new OrderCaller(UUID.randomUUID(), "ada@example.com", false);

    private final OrderService orders;
    private final ProductService products;
    private final ChargePaymentHandler charge;
    private final StubPaymentGateway gateway;
    private final JdbcTemplate jdbc;

    @Autowired
    ProductOrderTest(OrderService orders, ProductService products, ChargePaymentHandler charge,
                     StubPaymentGateway gateway, JdbcTemplate jdbc) {
        this.orders = orders;
        this.products = products;
        this.charge = charge;
        this.gateway = gateway;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void cleanTables() {
        jdbc.update("TRUNCATE order_items, orders, jobs, stock_reservations, products");
        gateway.reset();
    }

    @Test
    void productOrderIsPricedByTheServerAndReservesStock() {
        UUID kettle = product(3499, 10);

        OrderResponse order = orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 3), null).order();

        assertThat(order.amountCents()).isEqualTo(3 * 3499);
        assertThat(order.productId()).isEqualTo(kettle);
        assertThat(order.quantity()).isEqualTo(3);
        assertThat(stock(kettle)).isEqualTo(7);
    }

    @Test
    void manyCustomersBuyingTheLastUnitsNeverOversell() throws Exception {
        int unitsLeft = 5;
        int buyers = 20;
        UUID kettle = product(3499, unitsLeft);

        CountDownLatch start = new CountDownLatch(1);
        List<Future<OrderService.PlaceResult>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(buyers)) {
            for (int i = 0; i < buyers; i++) {
                OrderCaller buyer = new OrderCaller(UUID.randomUUID(), "buyer" + i + "@example.com", false);
                results.add(pool.submit(() -> {
                    start.await();
                    return orders.place(buyer, PlaceOrderRequest.forProduct(kettle, 1), null);
                }));
            }
            start.countDown();
        }

        int bought = 0;
        int soldOut = 0;
        for (Future<OrderService.PlaceResult> result : results) {
            try {
                result.get();
                bought++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).as("only 'sold out' is an acceptable failure").isInstanceOf(OutOfStockException.class);
                soldOut++;
            }
        }
        assertThat(bought).isEqualTo(unitsLeft);
        assertThat(soldOut).isEqualTo(buyers - unitsLeft);
        assertThat(stock(kettle)).isZero();
        assertThat(count("SELECT count(*) FROM orders WHERE product_id = ?", kettle)).isEqualTo(unitsLeft);
        assertThat(count("SELECT count(*) FROM stock_reservations WHERE product_id = ?", kettle)).isEqualTo(unitsLeft);
    }

    @Test
    void outOfStockOrderIsRefusedBeforeAnyJobIsQueued() {
        UUID kettle = product(3499, 2);

        assertThatThrownBy(() -> orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 3), null))
                .isInstanceOf(OutOfStockException.class);

        verify(queue, never()).enqueue(any());
        assertThat(count("SELECT count(*) FROM orders")).isZero();
        assertThat(stock(kettle)).isEqualTo(2);
    }

    @Test
    void unknownOrArchivedProductIsRefused() {
        UUID kettle = product(3499, 2);
        products.archive(kettle);

        assertThatThrownBy(() -> orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 1), null))
                .isInstanceOf(ProductNotFoundException.class);
        assertThatThrownBy(() -> orders.place(ADA, PlaceOrderRequest.forProduct(UUID.randomUUID(), 1), null))
                .isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void retriedRequestReservesStockOnlyOnce() {
        UUID kettle = product(3499, 10);

        var first = orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 2), "checkout-1");
        var retry = orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 2), "checkout-1");

        assertThat(retry.created()).isFalse();
        assertThat(retry.order().id()).isEqualTo(first.order().id());
        assertThat(stock(kettle)).isEqualTo(8);
    }

    @Test
    void reusedKeyForADifferentQuantityIsRefused() {
        UUID kettle = product(3499, 10);
        orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 2), "checkout-1");

        assertThatThrownBy(() -> orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 3), "checkout-1"))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(stock(kettle)).isEqualTo(8);
    }

    @Test
    void declinedPaymentGivesTheStockBackExactlyOnce() {
        UUID tv = product(600_000, 3); // 2 x $6,000 is over the stub's $10,000 limit, so it's declined
        UUID id = orders.place(ADA, PlaceOrderRequest.forProduct(tv, 2), null).order().id();
        assertThat(stock(tv)).isEqualTo(1);

        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id));
        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id, 2, 5)); // a re-run must not release again

        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PAYMENT_FAILED);
        assertThat(stock(tv)).isEqualTo(3);
    }

    @Test
    void givingUpOnAnOutageAlsoGivesTheStockBack() {
        UUID kettle = product(3499, 5);
        UUID id = orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 2), null).order().id();
        gateway.failNextCalls(1);

        assertThatThrownBy(() -> charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id, 5, 5)));

        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PAYMENT_FAILED);
        assertThat(stock(kettle)).isEqualTo(5);
    }

    @Test
    void successfulPaymentKeepsTheStock() {
        UUID kettle = product(3499, 5);
        UUID id = orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 2), null).order().id();

        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id));

        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PAID);
        assertThat(stock(kettle)).isEqualTo(3);
    }

    @Test
    void anAdminHoldingAnOldVersionCannotUndoAPurchase() {
        UUID kettle = product(3499, 5);
        long versionTheAdminSaw = products.get(kettle).version();
        orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 2), null); // stock 5 -> 3, version bumps

        assertThatThrownBy(() -> products.update(kettle,
                new ProductRequests.Update("Kettle", 3499L, 5, versionTheAdminSaw)))
                .isInstanceOf(com.aadil.shopqueue.catalog.StaleProductException.class);
        assertThat(stock(kettle)).isEqualTo(3);
    }

    // --- helpers ---------------------------------------------------------

    private UUID product(long priceCents, int stock) {
        return products.create(new ProductRequests.Create("Kettle", priceCents, stock)).id();
    }

    private int stock(UUID product) {
        return jdbc.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, product);
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }
}
