package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.aadil.shopqueue.catalog.ProductRequests;
import com.aadil.shopqueue.catalog.ProductService;
import com.aadil.shopqueue.client.JobQueueClient;
import com.aadil.shopqueue.client.JobQueueClientException;
import com.aadil.shopqueue.client.NewJob;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * HTTP contract for /api/orders, as logged-in customers. Login tokens are simulated with
 * spring-security-test's {@code jwt()} (real tokens are covered in SecurityRulesTest and the
 * pipeline test). The queue is mocked.
 */
@AutoConfigureMockMvc
class OrderControllerTest extends PostgresIntegrationTest {

    private static final UUID ADA = UUID.randomUUID();
    private static final UUID BOB = UUID.randomUUID();
    private static final String ORDER = """
            {"amountCents": 1999}
            """;

    @MockitoBean
    JobQueueClient queue;

    private final MockMvc mvc;
    private final JdbcTemplate jdbc;
    private final ProductService products;

    @Autowired
    OrderControllerTest(MockMvc mvc, JdbcTemplate jdbc, ProductService products) {
        this.mvc = mvc;
        this.jdbc = jdbc;
        this.products = products;
    }

    @BeforeEach
    void cleanTables() {
        jdbc.update("TRUNCATE order_items, orders, jobs, stock_reservations, products");
    }

    // --- placing ---------------------------------------------------------

    @Test
    void placeOrderReturns201ForTheLoggedInCustomerAndEnqueuesOnlyTheCharge() throws Exception {
        ResultActions result = place(ORDER, as(ADA, "ada@example.com"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/orders/")))
                .andExpect(jsonPath("$.customerId").value(ADA.toString()))
                .andExpect(jsonPath("$.customerEmail").value("ada@example.com"))
                .andExpect(jsonPath("$.amountCents").value(1999))
                .andExpect(jsonPath("$.status").value("PLACED"));
        UUID id = idOf(result);

        ArgumentCaptor<NewJob> job = ArgumentCaptor.forClass(NewJob.class);
        verify(queue).enqueue(job.capture());
        verifyNoMoreInteractions(queue);
        assertThat(job.getValue().type()).isEqualTo("CHARGE_PAYMENT");
        assertThat(job.getValue().idempotencyKey()).isEqualTo("order-" + id + "-CHARGE_PAYMENT");
    }

    @Test
    void emailInTheBodyIsIgnoredInFavourOfTheToken() throws Exception {
        place("""
                {"customerEmail": "someone-else@example.com", "amountCents": 1999}
                """, as(ADA, "ada@example.com"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerEmail").value("ada@example.com"));
    }

    @Test
    void invalidAmountsAreRejectedWith400() throws Exception {
        for (String body : new String[] {"{}", "{\"amountCents\": 0}", "{\"amountCents\": -5}"}) {
            place(body, as(ADA, "ada@example.com")).andExpect(status().isBadRequest());
        }
        assertThat(orderCount()).isZero();
    }

    @Test
    void queueDownReturns503AndSavesNothing() throws Exception {
        when(queue.enqueue(any())).thenThrow(new JobQueueClientException(500, "queue down"));

        place(ORDER, as(ADA, "ada@example.com")).andExpect(status().isServiceUnavailable());

        assertThat(orderCount()).isZero();
    }

    @Test
    void anonymousCallersGet401() throws Exception {
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(ORDER))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.status").value(401));
        mvc.perform(get("/api/orders/{id}", UUID.randomUUID())).andExpect(status().isUnauthorized());
        assertThat(orderCount()).isZero();
    }

    @Test
    void productOrderIsPricedFromTheCatalog() throws Exception {
        UUID kettle = products.create(new ProductRequests.Create("Kettle", 3499L, 10)).id();

        place("{\"productId\": \"%s\", \"quantity\": 2}".formatted(kettle), as(ADA, "ada@example.com"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.productId").value(kettle.toString()))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.amountCents").value(6998));
    }

    @Test
    void unknownProductIs422AndOutOfStockIs409() throws Exception {
        UUID kettle = products.create(new ProductRequests.Create("Kettle", 3499L, 1)).id();

        place("{\"productId\": \"%s\", \"quantity\": 1}".formatted(UUID.randomUUID()), as(ADA, "ada@example.com"))
                .andExpect(status().isUnprocessableEntity());
        place("{\"productId\": \"%s\", \"quantity\": 2}".formatted(kettle), as(ADA, "ada@example.com"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Only 1")));
    }

    @Test
    void multiItemOrderReturnsItsLines() throws Exception {
        UUID kettle = products.create(new ProductRequests.Create("Kettle", 3499L, 10)).id();
        UUID mug = products.create(new ProductRequests.Create("Mug", 899L, 10)).id();

        place("""
                {"items": [{"productId": "%s", "quantity": 1}, {"productId": "%s", "quantity": 4}]}
                """.formatted(kettle, mug), as(ADA, "ada@example.com"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountCents").value(3499 + 4 * 899))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].productId").value(mug.toString()))
                .andExpect(jsonPath("$.items[1].unitPriceCents").value(899))
                .andExpect(jsonPath("$.items[1].lineTotalCents").value(3596));
    }

    @Test
    void orderMustBeExactlyOneKindAndWellFormed() throws Exception {
        UUID kettle = UUID.randomUUID();
        String item = "{\"productId\": \"%s\", \"quantity\": 1}".formatted(kettle);
        for (String body : new String[] {
                "{\"amountCents\": 100, \"productId\": \"%s\", \"quantity\": 1}".formatted(kettle),
                "{\"amountCents\": 100, \"items\": [%s]}".formatted(item),
                "{\"productId\": \"%s\"}".formatted(kettle),
                "{\"quantity\": 1}",
                "{\"productId\": \"%s\", \"quantity\": 0}".formatted(kettle),
                "{\"items\": []}",
                "{\"items\": [null]}",
                "{\"items\": [{\"productId\": \"%s\", \"quantity\": 0}]}".formatted(kettle),
                "{\"items\": [{\"quantity\": 1}]}",
                "{\"items\": [%s, %s]}".formatted(item, item)}) {
            place(body, as(ADA, "ada@example.com")).andExpect(status().isBadRequest());
        }
        assertThat(orderCount()).isZero();
    }

    // --- viewing ---------------------------------------------------------

    @Test
    void customerSeesOwnOrder() throws Exception {
        UUID id = idOf(place(ORDER, as(ADA, "ada@example.com")));

        mvc.perform(get("/api/orders/{id}", id).with(as(ADA, "ada@example.com")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()));
    }

    @Test
    void anotherCustomersOrderLooksLikeItDoesNotExist() throws Exception {
        UUID id = idOf(place(ORDER, as(ADA, "ada@example.com")));

        mvc.perform(get("/api/orders/{id}", id).with(as(BOB, "bob@example.com")))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminSeesAnyOrder() throws Exception {
        UUID id = idOf(place(ORDER, as(ADA, "ada@example.com")));

        mvc.perform(get("/api/orders/{id}", id).with(asAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(ADA.toString()));
    }

    @Test
    void unknownOrderReturns404() throws Exception {
        mvc.perform(get("/api/orders/{id}", UUID.randomUUID()).with(as(ADA, "ada@example.com")))
                .andExpect(status().isNotFound());
    }

    // --- Idempotency-Key ---------------------------------------------------

    @Test
    void repeatedKeyReturns200WithTheSameOrder() throws Exception {
        UUID first = idOf(place(ORDER, "checkout-7f3a", as(ADA, "ada@example.com")).andExpect(status().isCreated()));

        ResultActions retry = place(ORDER, "checkout-7f3a", as(ADA, "ada@example.com"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotencyKey").value("checkout-7f3a"));

        assertThat(idOf(retry)).isEqualTo(first);
        assertThat(orderCount()).isEqualTo(1);
        verify(queue).enqueue(any()); // the retry didn't even reach the queue
    }

    @Test
    void sameKeyFromTwoCustomersCreatesTwoOrders() throws Exception {
        UUID adas = idOf(place(ORDER, "checkout-1", as(ADA, "ada@example.com")).andExpect(status().isCreated()));
        UUID bobs = idOf(place(ORDER, "checkout-1", as(BOB, "bob@example.com")).andExpect(status().isCreated()));

        assertThat(adas).isNotEqualTo(bobs);
        assertThat(orderCount()).isEqualTo(2);
    }

    @Test
    void reusedKeyWithDifferentAmountReturns422() throws Exception {
        place(ORDER, "checkout-7f3a", as(ADA, "ada@example.com")).andExpect(status().isCreated());

        place("""
                {"amountCents": 5000}
                """, "checkout-7f3a", as(ADA, "ada@example.com")).andExpect(status().isUnprocessableEntity());

        assertThat(orderCount()).isEqualTo(1);
    }

    @Test
    void withoutKeyEveryRequestIsANewOrder() throws Exception {
        place(ORDER, as(ADA, "ada@example.com")).andExpect(status().isCreated());
        place(ORDER, as(ADA, "ada@example.com")).andExpect(status().isCreated());

        assertThat(orderCount()).isEqualTo(2);
    }

    @Test
    void malformedKeyIsRejectedWith400() throws Exception {
        place(ORDER, "has spaces", as(ADA, "ada@example.com")).andExpect(status().isBadRequest());
        place(ORDER, "x".repeat(201), as(ADA, "ada@example.com")).andExpect(status().isBadRequest());

        assertThat(orderCount()).isZero();
    }

    // --- helpers ---------------------------------------------------------

    private static RequestPostProcessor as(UUID customerId, String email) {
        return jwt().jwt(token -> token.subject(customerId.toString()).claim("email", email))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    private static RequestPostProcessor asAdmin() {
        return jwt().jwt(token -> token.subject(UUID.randomUUID().toString()).claim("email", "admin@test.local"))
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private ResultActions place(String body, RequestPostProcessor caller) throws Exception {
        return mvc.perform(json(body).with(caller));
    }

    private ResultActions place(String body, String idempotencyKey, RequestPostProcessor caller) throws Exception {
        return mvc.perform(json(body).header("Idempotency-Key", idempotencyKey).with(caller));
    }

    private static MockHttpServletRequestBuilder json(String body) {
        return post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private UUID idOf(ResultActions result) throws Exception {
        return UUID.fromString(JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id"));
    }

    private long orderCount() {
        return jdbc.queryForObject("SELECT count(*) FROM orders", Long.class);
    }
}
