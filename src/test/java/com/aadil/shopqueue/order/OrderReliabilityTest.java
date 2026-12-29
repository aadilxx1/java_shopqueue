package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.aadil.shopqueue.client.JobQueueClient;
import com.aadil.shopqueue.client.JobQueueClientException;
import com.aadil.shopqueue.client.NewJob;
import com.aadil.shopqueue.order.payment.StubPaymentGateway;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Duplicate-order protection and the stuck-order sweeper, against a real database. */
class OrderReliabilityTest extends PostgresIntegrationTest {

    private static final Duration STALE_AFTER = Duration.ofMinutes(10);
    private static final int MAX_REDRIVES = 3;
    private static final PlaceOrderRequest ORDER = PlaceOrderRequest.forAmount(1999L);

    @MockitoBean
    JobQueueClient queue;

    /** Sees every order, so tests can inspect orders regardless of owner. */
    private static final OrderCaller ADMIN = new OrderCaller(UUID.randomUUID(), "admin@test.local", true);
    private static final OrderCaller ADA = new OrderCaller(UUID.randomUUID(), "ada@example.com", false);

    private final OrderService orders;
    private final ChargePaymentHandler charge;
    private final SendOrderEmailHandler email;
    private final StubPaymentGateway gateway;
    private final JdbcTemplate jdbc;

    @Autowired
    OrderReliabilityTest(OrderService orders, ChargePaymentHandler charge, SendOrderEmailHandler email,
                         StubPaymentGateway gateway, JdbcTemplate jdbc) {
        this.orders = orders;
        this.charge = charge;
        this.email = email;
        this.gateway = gateway;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void reset() {
        jdbc.update("TRUNCATE order_items, orders, jobs");
        gateway.reset();
    }

    // --- idempotent placement -------------------------------------------------

    @Test
    void sameKeyAlwaysMapsToSameOrderId() {
        assertThat(OrderService.orderIdFor(ADA.customerId(), "checkout-1")).isEqualTo(OrderService.orderIdFor(ADA.customerId(), "checkout-1"));
        assertThat(OrderService.orderIdFor(ADA.customerId(), "checkout-1")).isNotEqualTo(OrderService.orderIdFor(ADA.customerId(), "checkout-2"));
    }

    @Test
    void concurrentRetriesWithSameKeyCreateOneOrder() throws Exception {
        int requests = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<OrderService.PlaceResult>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
            for (int i = 0; i < requests; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return orders.place(ADA, ORDER, "double-click");
                }));
            }
            start.countDown();
        }

        Set<UUID> ids = new java.util.HashSet<>();
        int created = 0;
        for (Future<OrderService.PlaceResult> f : results) {
            ids.add(f.get().order().id());
            created += f.get().created() ? 1 : 0;
        }
        assertThat(ids).hasSize(1);
        assertThat(created).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isEqualTo(1);

        // Every request that reached the queue asked for the same charge job, which the
        // queue's own idempotency key collapses into one.
        ArgumentCaptor<NewJob> jobs = ArgumentCaptor.forClass(NewJob.class);
        verify(queue, org.mockito.Mockito.atLeastOnce()).enqueue(jobs.capture());
        assertThat(jobs.getAllValues()).extracting(NewJob::idempotencyKey).containsOnly(
                "order-" + ids.iterator().next() + "-CHARGE_PAYMENT");
    }

    // --- sweeper ---------------------------------------------------------

    @Test
    void stuckPlacedOrderGetsAFreshChargeJob() {
        UUID id = place();
        makeStale(id);

        assertThat(sweep()).containsExactly(id);

        assertThat(enqueuedKeys()).containsExactly("order-" + id + "-CHARGE_PAYMENT-redrive-1");
        assertThat(orders.get(id, ADMIN).redriveCount()).isEqualTo(1);
    }

    @Test
    void paidOrderWhoseFollowUpsWereNeverEnqueuedGetsThem() {
        // The charge goes through, then the queue is down when the handler enqueues follow-ups.
        UUID id = place();
        doThrow(new JobQueueClientException(503, "queue down")).when(queue).enqueue(any());
        try {
            charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id));
        } catch (JobQueueClientException expected) {
            // the job would be retried; assume its retries all failed too
        }
        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PAID);
        org.mockito.Mockito.reset(queue);
        makeStale(id);

        assertThat(sweep()).containsExactly(id);

        assertThat(enqueuedKeys()).containsExactly(
                "order-" + id + "-SEND_ORDER_EMAIL-redrive-1",
                "order-" + id + "-GENERATE_INVOICE_PDF-redrive-1",
                "order-" + id + "-NOTIFY_WAREHOUSE-redrive-1");
    }

    @Test
    void onlyTheMissingFollowUpsAreRedriven() {
        UUID id = placePaid();
        email.handle(TestJobs.forOrder("SEND_ORDER_EMAIL", id));
        makeStale(id);

        sweep();

        assertThat(enqueuedKeys()).containsExactly(
                "order-" + id + "-GENERATE_INVOICE_PDF-redrive-1",
                "order-" + id + "-NOTIFY_WAREHOUSE-redrive-1");
    }

    @Test
    void ordersWithRecentProgressAreLeftAlone() {
        place();

        assertThat(sweep()).isEmpty();
        verify(queue, never()).enqueue(any());
    }

    @Test
    void finishedOrdersAreNeverRedriven() {
        UUID failed = place();
        jdbc.update("UPDATE orders SET status = 'PAYMENT_FAILED' WHERE id = ?", failed);
        makeStale(failed);

        assertThat(sweep()).isEmpty();
    }

    @Test
    void redrivenOrderWaitsUntilItIsStaleAgain() {
        UUID id = place();
        makeStale(id);
        sweep();

        assertThat(sweep()).as("redrive bumped updated_at").isEmpty();

        makeStale(id);
        assertThat(sweep()).containsExactly(id);
        assertThat(enqueuedKeys()).containsExactly(
                "order-" + id + "-CHARGE_PAYMENT-redrive-1",
                "order-" + id + "-CHARGE_PAYMENT-redrive-2");
    }

    @Test
    void gaveUpOrdersStopBeingRedriven() {
        UUID id = place();
        for (int i = 0; i < MAX_REDRIVES; i++) {
            makeStale(id);
            assertThat(sweep()).containsExactly(id);
        }

        makeStale(id);
        assertThat(sweep()).isEmpty();
        assertThat(orders.get(id, ADMIN).redriveCount()).isEqualTo(MAX_REDRIVES);
    }

    @Test
    void queueOutageForOneOrderDoesNotStopTheRest() {
        UUID first = place();
        UUID second = place();
        makeStale(first);
        makeStale(second);
        when(queue.enqueue(any())).thenThrow(new JobQueueClientException(503, "queue down")).thenReturn(null);

        List<UUID> redriven = sweep();

        assertThat(redriven).hasSize(1);
        assertThat(orders.get(first, ADMIN).redriveCount()).isEqualTo(1);
        assertThat(orders.get(second, ADMIN).redriveCount()).isEqualTo(1);
    }

    @Test
    void redrivenChargeJobPaysTheOrder() {
        UUID id = place();
        makeStale(id);
        sweep();

        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id));

        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PAID);
        assertThat(gateway.chargeCount()).isEqualTo(1);
    }

    // --- helpers ---------------------------------------------------------

    private UUID place() {
        UUID id = orders.place(ADA, ORDER, null).order().id();
        clearInvocations(queue);
        return id;
    }

    private UUID placePaid() {
        UUID id = place();
        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id));
        clearInvocations(queue);
        return id;
    }

    private List<UUID> sweep() {
        return orders.redriveStale(STALE_AFTER, MAX_REDRIVES, 100);
    }

    private List<String> enqueuedKeys() {
        ArgumentCaptor<NewJob> jobs = ArgumentCaptor.forClass(NewJob.class);
        verify(queue, org.mockito.Mockito.atLeast(0)).enqueue(jobs.capture());
        return jobs.getAllValues().stream().map(NewJob::idempotencyKey).collect(Collectors.toList());
    }

    /** Backdates updated_at; the trigger would overwrite it, so it's off for this one statement. */
    private void makeStale(UUID id) {
        jdbc.execute("ALTER TABLE orders DISABLE TRIGGER orders_set_updated_at");
        try {
            jdbc.update("UPDATE orders SET updated_at = now() - interval '1 hour' WHERE id = ?", id);
        } finally {
            jdbc.execute("ALTER TABLE orders ENABLE TRIGGER orders_set_updated_at");
        }
    }
}
