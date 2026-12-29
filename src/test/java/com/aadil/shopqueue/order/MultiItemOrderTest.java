package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.aadil.shopqueue.catalog.OutOfStockException;
import com.aadil.shopqueue.catalog.ProductRequests;
import com.aadil.shopqueue.catalog.ProductService;
import com.aadil.shopqueue.client.JobQueueClient;
import com.aadil.shopqueue.order.payment.StubPaymentGateway;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Orders with several line items: totals, price history, all-or-nothing stock, and races. */
class MultiItemOrderTest extends PostgresIntegrationTest {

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
    MultiItemOrderTest(OrderService orders, ProductService products, ChargePaymentHandler charge,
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
    void totalIsTheSumOfTheLinesPricedByTheServer() {
        UUID kettle = product("Kettle", 3499, 10);
        UUID mug = product("Mug", 899, 10);

        OrderResponse order = orders.place(ADA, items(line(kettle, 1), line(mug, 4)), null).order();

        assertThat(order.amountCents()).isEqualTo(3499 + 4 * 899);
        assertThat(order.items()).hasSize(2);
        assertThat(order.items().get(0)).isEqualTo(new OrderItemResponse(kettle, 1, 3499, 3499));
        assertThat(order.items().get(1)).isEqualTo(new OrderItemResponse(mug, 4, 899, 3596));
        assertThat(order.productId()).as("deprecated field only set for one-line orders").isNull();
        assertThat(stock(kettle)).isEqualTo(9);
        assertThat(stock(mug)).isEqualTo(6);
    }

    @Test
    void priceChangesAfterwardsDoNotChangeThePlacedOrder() {
        UUID kettle = product("Kettle", 3499, 10);
        UUID id = orders.place(ADA, items(line(kettle, 2)), null).order().id();

        long version = products.get(kettle).version();
        products.update(kettle, new ProductRequests.Update("Kettle", 4999L, 8, version));

        OrderResponse order = orders.get(id, ADA);
        assertThat(order.amountCents()).isEqualTo(6998);
        assertThat(order.items().getFirst().unitPriceCents()).isEqualTo(3499);
        assertThat(order.items().getFirst().lineTotalCents()).isEqualTo(6998);
    }

    @Test
    void oneShortLineRefusesTheWholeOrderAndTakesNothing() {
        UUID kettle = product("Kettle", 3499, 10);
        UUID mug = product("Mug", 899, 1);

        assertThatThrownBy(() -> orders.place(ADA, items(line(kettle, 2), line(mug, 3)), null))
                .isInstanceOf(OutOfStockException.class);

        assertThat(stock(kettle)).isEqualTo(10);
        assertThat(stock(mug)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
        verify(queue, never()).enqueue(any());
    }

    @Test
    void lineGoingShortAfterTheEarlyCheckStillTakesNothing() {
        // Passes the cheap quote, then the stock vanishes before reserve: the reservation of the
        // first line must roll back with the rest.
        UUID kettle = product("Kettle", 3499, 10);
        UUID mug = product("Mug", 899, 3);
        jdbc.update("UPDATE products SET stock = 0 WHERE id = ?", mug); // as if someone else bought them

        assertThatThrownBy(() -> orders.place(ADA, items(line(kettle, 2), line(mug, 3)), null))
                .isInstanceOf(OutOfStockException.class);
        assertThat(stock(kettle)).isEqualTo(10);
    }

    @Test
    void declinedMultiItemOrderReturnsEveryLinesStockOnce() {
        UUID tv = product("TV", 600_000, 3);
        UUID cable = product("Cable", 1500, 10);
        UUID id = orders.place(ADA, items(line(tv, 2), line(cable, 3)), null).order().id(); // over the decline limit

        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id));
        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id, 2, 5));

        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PAYMENT_FAILED);
        assertThat(stock(tv)).isEqualTo(3);
        assertThat(stock(cable)).isEqualTo(10);
    }

    @Test
    void retryWithTheSameItemsInAnotherOrderIsTheSameOrder() {
        UUID kettle = product("Kettle", 3499, 10);
        UUID mug = product("Mug", 899, 10);
        var first = orders.place(ADA, items(line(kettle, 1), line(mug, 2)), "checkout-1");

        var retry = orders.place(ADA, items(line(mug, 2), line(kettle, 1)), "checkout-1");

        assertThat(retry.created()).isFalse();
        assertThat(retry.order().id()).isEqualTo(first.order().id());
        assertThat(stock(kettle)).isEqualTo(9);
        assertThat(stock(mug)).isEqualTo(8);
    }

    @Test
    void retryWithDifferentItemsIsRefused() {
        UUID kettle = product("Kettle", 3499, 10);
        UUID mug = product("Mug", 899, 10);
        orders.place(ADA, items(line(kettle, 1)), "checkout-1");

        assertThatThrownBy(() -> orders.place(ADA, items(line(kettle, 1), line(mug, 1)), "checkout-1"))
                .isInstanceOf(IdempotencyKeyReusedException.class);
    }

    @Test
    void singleProductFormBecomesAOneLineOrder() {
        UUID kettle = product("Kettle", 3499, 10);

        OrderResponse order = orders.place(ADA, PlaceOrderRequest.forProduct(kettle, 2), null).order();

        assertThat(order.items()).containsExactly(new OrderItemResponse(kettle, 2, 3499, 6998));
        assertThat(order.productId()).isEqualTo(kettle);
        assertThat(order.quantity()).isEqualTo(2);
    }

    @Test
    void amountOnlyOrderHasNoItems() {
        OrderResponse order = orders.place(ADA, PlaceOrderRequest.forAmount(1999), null).order();

        assertThat(order.items()).isEmpty();
        assertThat(order.amountCents()).isEqualTo(1999);
    }

    @Test
    void ordersTakingTheSameProductsInOppositeOrderNeitherDeadlockNorOversell() throws Exception {
        // Half the buyers list A then B, half list B then A. Stock is updated in a fixed
        // product order, so their row locks can't wait on each other in a cycle. Fewer buyers
        // than InventoryService.MAX_ATTEMPTS, so the retry limit can't be what fails anyone:
        // a buyer only loses a race when a rival commits, and there are at most 7 rivals.
        UUID a = product("A", 100, 40);
        UUID b = product("B", 100, 40);
        int buyers = 8;

        CountDownLatch start = new CountDownLatch(1);
        List<Future<OrderService.PlaceResult>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(buyers)) {
            for (int i = 0; i < buyers; i++) {
                OrderCaller buyer = new OrderCaller(UUID.randomUUID(), "buyer" + i + "@example.com", false);
                PlaceOrderRequest request = i % 2 == 0 ? items(line(a, 1), line(b, 1)) : items(line(b, 1), line(a, 1));
                results.add(pool.submit(() -> {
                    start.await();
                    return orders.place(buyer, request, null);
                }));
            }
            start.countDown();
        }

        for (Future<OrderService.PlaceResult> result : results) {
            assertThat(result.get().created()).isTrue(); // would throw if any buyer deadlocked or failed
        }
        assertThat(stock(a)).isEqualTo(40 - buyers);
        assertThat(stock(b)).isEqualTo(40 - buyers);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_items", Long.class)).isEqualTo(2L * buyers);
    }

    // --- helpers ---------------------------------------------------------

    private UUID product(String name, long priceCents, int stock) {
        return products.create(new ProductRequests.Create(name, priceCents, stock)).id();
    }

    private static OrderItemRequest line(UUID productId, int quantity) {
        return new OrderItemRequest(productId, quantity);
    }

    private static PlaceOrderRequest items(OrderItemRequest... lines) {
        return PlaceOrderRequest.forItems(List.of(lines));
    }

    private int stock(UUID product) {
        return jdbc.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, product);
    }
}
