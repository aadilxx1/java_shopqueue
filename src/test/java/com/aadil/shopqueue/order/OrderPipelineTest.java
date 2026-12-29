package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.aadil.shopqueue.order.email.StubEmailSender;
import com.aadil.shopqueue.order.payment.StubPaymentGateway;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;

/**
 * The whole monolith end to end: a customer registers and logs in, places an order over HTTP
 * with their token, and the real JobQueueClient (with the service token) calls
 * the real queue API, the real worker bean running all four handlers, and stubs that fail.
 *
 * <p>The port is fixed up front (not RANDOM_PORT) because the JobQueueClient bean needs
 * its base URL before the server has started. The context is closed after this class so
 * its worker can't go on to claim jobs that other test classes create.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestPropertySource(properties = {
        "shopqueue.worker.enabled=true",
        "shopqueue.worker.poll-interval=100ms",
        "shopqueue.worker.heartbeat-interval=1s",
        "shopqueue.retry.base-delay=100ms",
        "shopqueue.retry.max-delay=200ms"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OrderPipelineTest extends PostgresIntegrationTest {

    private static final int PORT = freePort();
    private static final Duration WAIT = Duration.ofSeconds(20);

    @DynamicPropertySource
    static void serverPort(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> PORT);
        registry.add("shopqueue.queue-client.base-url", () -> "http://localhost:" + PORT);
    }

    private final RestClient http;
    private final JdbcTemplate jdbc;
    private final StubPaymentGateway gateway;
    private final StubEmailSender mail;

    @Autowired
    OrderPipelineTest(RestClient.Builder builder, JdbcTemplate jdbc, StubPaymentGateway gateway, StubEmailSender mail) {
        this.http = builder.baseUrl("http://localhost:" + PORT).build();
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.mail = mail;
    }

    /** Bearer token of a customer registered and logged in over HTTP, like a real client. */
    private String token;

    @BeforeEach
    void reset() {
        jdbc.update("TRUNCATE order_items, orders, jobs, stock_reservations, products");
        gateway.reset();
        mail.reset();
        token = registerAndLogIn("ada-" + UUID.randomUUID() + "@example.com");
    }

    @Test
    void orderIsFulfilledDespiteFlakyPaymentAndEmail() {
        gateway.failNextCalls(2);
        mail.failNextCalls(1);

        OrderResponse placed = place(4250);
        assertThat(placed.status()).isEqualTo(OrderStatus.PLACED);

        await().atMost(WAIT).until(() -> get(placed.id()).status() == OrderStatus.FULFILLED);

        OrderResponse order = get(placed.id());
        assertThat(order.paymentId()).startsWith("pay_");
        assertThat(order.invoiceNumber()).startsWith("INV-");
        assertThat(gateway.chargeCount()).as("charged exactly once despite retries").isEqualTo(1);
        assertThat(mail.sent()).singleElement().satisfies(sent -> assertThat(sent.body()).contains("$42.50"));

        await().atMost(WAIT).until(() -> jobs().values().stream().allMatch(j -> j.status().equals("SUCCEEDED")));
        Map<String, Job> jobs = jobs();
        assertThat(jobs).containsOnlyKeys(OrderJobs.CHARGE_PAYMENT, OrderJobs.SEND_ORDER_EMAIL,
                OrderJobs.GENERATE_INVOICE_PDF, OrderJobs.NOTIFY_WAREHOUSE);
        // 2 gateway failures + 1 success; one more if the worker claimed the job before the order row committed.
        assertThat(jobs.get(OrderJobs.CHARGE_PAYMENT).attempts()).isBetween(3, 4);
        assertThat(jobs.get(OrderJobs.SEND_ORDER_EMAIL).attempts()).isEqualTo(2);
        assertThat(jobs.get(OrderJobs.GENERATE_INVOICE_PDF).attempts()).isEqualTo(1);
        assertThat(jobs.get(OrderJobs.NOTIFY_WAREHOUSE).attempts()).isEqualTo(1);
    }

    @Test
    void multiItemOrderIsFulfilledAndKeepsItsStock() {
        String adminToken = logIn(ADMIN_EMAIL, ADMIN_PASSWORD);
        String kettleId = createProduct(adminToken, "Kettle", 3499, 10);
        String mugId = createProduct(adminToken, "Mug", 899, 10);

        OrderResponse placed = http.post().uri("/api/orders")
                .header("Authorization", "Bearer " + token)
                .body(Map.of("items", List.of(
                        Map.of("productId", kettleId, "quantity", 2),
                        Map.of("productId", mugId, "quantity", 3))))
                .retrieve()
                .body(OrderResponse.class);
        assertThat(placed.amountCents()).isEqualTo(2 * 3499 + 3 * 899);
        assertThat(placed.items()).hasSize(2);

        await().atMost(WAIT).until(() -> get(placed.id()).status() == OrderStatus.FULFILLED);
        assertThat(stockOf(kettleId)).isEqualTo(8);
        assertThat(stockOf(mugId)).isEqualTo(7);
    }

    private String createProduct(String adminToken, String name, long priceCents, int stock) {
        Map<?, ?> product = http.post().uri("/api/admin/products")
                .header("Authorization", "Bearer " + adminToken)
                .body(Map.of("name", name, "priceCents", priceCents, "stock", stock))
                .retrieve()
                .body(Map.class);
        return (String) product.get("id");
    }

    private Object stockOf(String productId) {
        return http.get().uri("/api/products/{id}", productId).retrieve().body(Map.class).get("stock");
    }

    @Test
    void declinedOrderStopsAfterPayment() {
        OrderResponse placed = place(5_000_000);

        await().atMost(WAIT).until(() -> get(placed.id()).status() == OrderStatus.PAYMENT_FAILED);
        await().atMost(WAIT).until(() -> "SUCCEEDED".equals(jobs().get(OrderJobs.CHARGE_PAYMENT).status()));

        assertThat(get(placed.id()).failureReason()).contains("declined");
        assertThat(jobs()).containsOnlyKeys(OrderJobs.CHARGE_PAYMENT);
        assertThat(mail.sent()).isEmpty();
    }

    // --- helpers ---------------------------------------------------------

    private record Job(String status, int attempts) {
    }

    private String registerAndLogIn(String email) {
        http.post().uri("/api/auth/register")
                .body(Map.of("email", email, "password", "correct-horse-battery"))
                .retrieve().toBodilessEntity();
        return logIn(email, "correct-horse-battery");
    }

    private String logIn(String email, String password) {
        Map<?, ?> login = http.post().uri("/api/auth/login")
                .body(Map.of("email", email, "password", password))
                .retrieve().body(Map.class);
        return (String) login.get("accessToken");
    }

    private OrderResponse place(long amountCents) {
        return http.post().uri("/api/orders")
                .header("Authorization", "Bearer " + token)
                .body(Map.of("amountCents", amountCents))
                .retrieve()
                .body(OrderResponse.class);
    }

    private OrderResponse get(UUID id) {
        return http.get().uri("/api/orders/{id}", id)
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .body(OrderResponse.class);
    }

    private Map<String, Job> jobs() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT type, status, attempts FROM jobs");
        return rows.stream().collect(java.util.stream.Collectors.toMap(
                row -> (String) row.get("type"),
                row -> new Job((String) row.get("status"), ((Number) row.get("attempts")).intValue())));
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
