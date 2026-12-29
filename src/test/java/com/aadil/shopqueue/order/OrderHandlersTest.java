package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.aadil.shopqueue.client.JobQueueClient;
import com.aadil.shopqueue.client.NewJob;
import com.aadil.shopqueue.client.QueuedJob;
import com.aadil.shopqueue.order.email.EmailDeliveryException;
import com.aadil.shopqueue.order.email.StubEmailSender;
import com.aadil.shopqueue.order.payment.PaymentUnavailableException;
import com.aadil.shopqueue.order.payment.StubPaymentGateway;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Each handler against a real database and the real stubs; the queue is mocked. */
class OrderHandlersTest extends PostgresIntegrationTest {

    private static final long SMALL_ORDER = 1999;
    private static final long OVER_LIMIT = 2_000_000; // stub declines above $10,000

    @MockitoBean
    JobQueueClient queue;

    /** Sees every order, so tests can inspect orders regardless of owner. */
    private static final OrderCaller ADMIN = new OrderCaller(UUID.randomUUID(), "admin@test.local", true);
    private static final OrderCaller ADA = new OrderCaller(UUID.randomUUID(), "ada@example.com", false);

    private final OrderService orders;
    private final ChargePaymentHandler charge;
    private final SendOrderEmailHandler email;
    private final GenerateInvoiceHandler invoice;
    private final NotifyWarehouseHandler warehouse;
    private final StubPaymentGateway gateway;
    private final StubEmailSender mail;
    private final JdbcTemplate jdbc;

    @Autowired
    OrderHandlersTest(OrderService orders, ChargePaymentHandler charge, SendOrderEmailHandler email,
                      GenerateInvoiceHandler invoice, NotifyWarehouseHandler warehouse,
                      StubPaymentGateway gateway, StubEmailSender mail, JdbcTemplate jdbc) {
        this.orders = orders;
        this.charge = charge;
        this.email = email;
        this.invoice = invoice;
        this.warehouse = warehouse;
        this.gateway = gateway;
        this.mail = mail;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void reset() {
        jdbc.update("TRUNCATE order_items, orders, jobs");
        gateway.reset();
        mail.reset();
    }

    // --- CHARGE_PAYMENT --------------------------------------------------

    @Test
    void successfulChargeMarksPaidAndEnqueuesFollowUps() {
        UUID id = placeOrder(SMALL_ORDER);

        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id));

        OrderResponse order = orders.get(id, ADMIN);
        assertThat(order.status()).isEqualTo(OrderStatus.PAID);
        assertThat(order.paymentId()).startsWith("pay_");

        ArgumentCaptor<NewJob> jobs = ArgumentCaptor.forClass(NewJob.class);
        verify(queue, times(3)).enqueue(jobs.capture());
        assertThat(jobs.getAllValues()).extracting(NewJob::type)
                .containsExactly("SEND_ORDER_EMAIL", "GENERATE_INVOICE_PDF", "NOTIFY_WAREHOUSE");
        assertThat(jobs.getAllValues()).extracting(NewJob::idempotencyKey)
                .allSatisfy(key -> assertThat(key).startsWith("order-" + id + "-"));
    }

    @Test
    void declinedCardFailsOrderWithoutRetryOrFollowUps() {
        UUID id = placeOrder(OVER_LIMIT);

        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id)); // returns normally: no point retrying

        OrderResponse order = orders.get(id, ADMIN);
        assertThat(order.status()).isEqualTo(OrderStatus.PAYMENT_FAILED);
        assertThat(order.failureReason()).contains("declined");
        verify(queue, never()).enqueue(any());
    }

    @Test
    void gatewayOutageIsRetriedAndLeavesOrderPlaced() {
        UUID id = placeOrder(SMALL_ORDER);
        gateway.failNextCalls(1);

        assertThatThrownBy(() -> charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id, 1, 5)))
                .isInstanceOf(PaymentUnavailableException.class);

        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PLACED);
        verify(queue, never()).enqueue(any());
    }

    @Test
    void gatewayOutageOnLastAttemptFailsOrder() {
        UUID id = placeOrder(SMALL_ORDER);
        gateway.failNextCalls(1);

        assertThatThrownBy(() -> charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id, 5, 5)))
                .isInstanceOf(PaymentUnavailableException.class);

        OrderResponse order = orders.get(id, ADMIN);
        assertThat(order.status()).isEqualTo(OrderStatus.PAYMENT_FAILED);
        assertThat(order.failureReason()).startsWith("Gave up after 5 attempts");
    }

    @Test
    void retryAfterOutageChargesExactlyOnce() {
        UUID id = placeOrder(SMALL_ORDER);
        gateway.failNextCalls(1);
        assertThatThrownBy(() -> charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id, 1, 5)));

        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id, 2, 5));

        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PAID);
        assertThat(gateway.chargeCount()).isEqualTo(1);
    }

    @Test
    void rerunAfterPaymentDoesNotChargeAgainButReEnqueuesFollowUps() {
        UUID id = placeOrder(SMALL_ORDER);
        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id));
        String paymentId = orders.get(id, ADMIN).paymentId();

        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id, 2, 5));

        assertThat(gateway.chargeCount()).isEqualTo(1);
        assertThat(orders.get(id, ADMIN).paymentId()).isEqualTo(paymentId);
        verify(queue, times(6)).enqueue(any()); // same idempotency keys, so still 3 jobs in the queue
    }

    @Test
    void missingOrderFailsSoTheJobIsRetried() {
        // E.g. the job was claimed before place() committed the order row.
        assertThatThrownBy(() -> charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", UUID.randomUUID())))
                .isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    void jobWithoutOrderIdIsRejected() {
        Instant now = Instant.now();
        QueuedJob bad = new QueuedJob(UUID.randomUUID(), "CHARGE_PAYMENT", JsonNodeFactory.instance.objectNode(),
                QueuedJob.Status.RUNNING, null, 1, 5, now, "test-worker", now, null, now, now);

        assertThatThrownBy(() -> charge.handle(bad)).isInstanceOf(IllegalArgumentException.class);
    }

    // --- follow-ups --------------------------------------------------------

    @Test
    void confirmationEmailIsSentOnce() {
        UUID id = placePaidOrder();

        email.handle(TestJobs.forOrder("SEND_ORDER_EMAIL", id));
        email.handle(TestJobs.forOrder("SEND_ORDER_EMAIL", id, 2, 5));

        assertThat(mail.sent()).singleElement().satisfies(sent -> {
            assertThat(sent.to()).isEqualTo("ada@example.com");
            assertThat(sent.subject()).contains(id.toString().substring(0, 8));
            assertThat(sent.body()).contains("$19.99");
        });
        assertThat(orders.get(id, ADMIN).emailSentAt()).isNotNull();
    }

    @Test
    void emailOutageIsRetriedAndNothingIsRecorded() {
        UUID id = placePaidOrder();
        mail.failNextCalls(1);

        assertThatThrownBy(() -> email.handle(TestJobs.forOrder("SEND_ORDER_EMAIL", id)))
                .isInstanceOf(EmailDeliveryException.class);

        assertThat(mail.sent()).isEmpty();
        assertThat(orders.get(id, ADMIN).emailSentAt()).isNull();
    }

    @Test
    void invoiceNumberIsRecordedOnceAndKept() {
        UUID id = placePaidOrder();

        invoice.handle(TestJobs.forOrder("GENERATE_INVOICE_PDF", id));
        String number = orders.get(id, ADMIN).invoiceNumber();
        invoice.handle(TestJobs.forOrder("GENERATE_INVOICE_PDF", id, 2, 5));

        assertThat(number).startsWith("INV-");
        assertThat(orders.get(id, ADMIN).invoiceNumber()).isEqualTo(number);
        assertThat(orders.get(id, ADMIN).invoiceGeneratedAt()).isNotNull();
    }

    @Test
    void orderIsFulfilledOnlyOnceAllThreeFollowUpsAreDone() {
        UUID id = placePaidOrder();

        warehouse.handle(TestJobs.forOrder("NOTIFY_WAREHOUSE", id));
        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PAID);
        invoice.handle(TestJobs.forOrder("GENERATE_INVOICE_PDF", id));
        assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.PAID);
        email.handle(TestJobs.forOrder("SEND_ORDER_EMAIL", id));

        OrderResponse order = orders.get(id, ADMIN);
        assertThat(order.status()).isEqualTo(OrderStatus.FULFILLED);
        assertThat(order.warehouseNotifiedAt()).isNotNull();
    }

    @Test
    void concurrentFollowUpsAlwaysEndFulfilled() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            ids.add(placePaidOrder());
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (UUID id : ids) {
                tasks.add(() -> run(() -> email.handle(TestJobs.forOrder("SEND_ORDER_EMAIL", id))));
                tasks.add(() -> run(() -> invoice.handle(TestJobs.forOrder("GENERATE_INVOICE_PDF", id))));
                tasks.add(() -> run(() -> warehouse.handle(TestJobs.forOrder("NOTIFY_WAREHOUSE", id))));
            }
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get();
            }
        }

        assertThat(ids).allSatisfy(id -> assertThat(orders.get(id, ADMIN).status()).isEqualTo(OrderStatus.FULFILLED));
    }

    // --- helpers ---------------------------------------------------------

    private UUID placeOrder(long amountCents) {
        UUID id = orders.place(ADA, PlaceOrderRequest.forAmount(amountCents), null).order().id();
        clearInvocations(queue);
        return id;
    }

    private UUID placePaidOrder() {
        UUID id = placeOrder(SMALL_ORDER);
        charge.handle(TestJobs.forOrder("CHARGE_PAYMENT", id));
        clearInvocations(queue);
        return id;
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static Void run(ThrowingRunnable r) throws Exception {
        r.run();
        return null;
    }
}
