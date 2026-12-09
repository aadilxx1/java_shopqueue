package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aadil.shopqueue.PostgresIntegrationTest;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** HTTP contract for /api/orders. The queue is mocked; the pipeline itself is in OrderPipelineTest. */
@AutoConfigureMockMvc
class OrderControllerTest extends PostgresIntegrationTest {

    @MockitoBean
    JobQueueClient queue;

    private final MockMvc mvc;
    private final JdbcTemplate jdbc;

    @Autowired
    OrderControllerTest(MockMvc mvc, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void cleanTables() {
        jdbc.update("TRUNCATE orders, jobs");
    }

    @Test
    void placeOrderReturns201AndEnqueuesOnlyTheCharge() throws Exception {
        ResultActions result = placeOrder("""
                {"customerEmail": "ada@example.com", "amountCents": 1999}
                """)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/orders/")))
                .andExpect(jsonPath("$.customerEmail").value("ada@example.com"))
                .andExpect(jsonPath("$.amountCents").value(1999))
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.paymentId").isEmpty());
        UUID id = idOf(result);

        ArgumentCaptor<NewJob> job = ArgumentCaptor.forClass(NewJob.class);
        verify(queue).enqueue(job.capture());
        verifyNoMoreInteractions(queue);
        assertThat(job.getValue().type()).isEqualTo("CHARGE_PAYMENT");
        assertThat(job.getValue().idempotencyKey()).isEqualTo("order-" + id + "-CHARGE_PAYMENT");
        assertThat(job.getValue().payload().get("orderId").asText()).isEqualTo(id.toString());
    }

    @Test
    void getReturnsPlacedOrder() throws Exception {
        UUID id = idOf(placeOrder("""
                {"customerEmail": "ada@example.com", "amountCents": 500}
                """));

        mvc.perform(get("/api/orders/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("PLACED"));
    }

    @Test
    void getUnknownOrderReturns404() throws Exception {
        mvc.perform(get("/api/orders/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidOrdersAreRejectedWith400() throws Exception {
        for (String body : new String[] {
                "{\"customerEmail\": \"\", \"amountCents\": 100}",
                "{\"customerEmail\": \"not-an-email\", \"amountCents\": 100}",
                "{\"customerEmail\": \"ada@example.com\"}",
                "{\"customerEmail\": \"ada@example.com\", \"amountCents\": 0}",
                "{\"customerEmail\": \"ada@example.com\", \"amountCents\": -5}"}) {
            placeOrder(body).andExpect(status().isBadRequest());
        }
        assertThat(orderCount()).isZero();
    }

    @Test
    void queueDownReturns503AndSavesNothing() throws Exception {
        when(queue.enqueue(any())).thenThrow(new JobQueueClientException(500, "queue down"));

        placeOrder("""
                {"customerEmail": "ada@example.com", "amountCents": 1999}
                """)
                .andExpect(status().isServiceUnavailable());

        assertThat(orderCount()).isZero();
    }

    // --- Idempotency-Key ---------------------------------------------------

    @Test
    void repeatedIdempotencyKeyReturns200WithTheSameOrder() throws Exception {
        String body = """
                {"customerEmail": "ada@example.com", "amountCents": 1999}
                """;
        UUID first = idOf(placeOrder(body, "checkout-7f3a").andExpect(status().isCreated()));

        ResultActions retry = placeOrder(body, "checkout-7f3a")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotencyKey").value("checkout-7f3a"));

        assertThat(idOf(retry)).isEqualTo(first);
        assertThat(orderCount()).isEqualTo(1);
        verify(queue).enqueue(any()); // the retry didn't even reach the queue
    }

    @Test
    void reusedKeyWithDifferentOrderReturns422() throws Exception {
        placeOrder("""
                {"customerEmail": "ada@example.com", "amountCents": 1999}
                """, "checkout-7f3a").andExpect(status().isCreated());

        placeOrder("""
                {"customerEmail": "ada@example.com", "amountCents": 5000}
                """, "checkout-7f3a").andExpect(status().isUnprocessableEntity());

        assertThat(orderCount()).isEqualTo(1);
    }

    @Test
    void withoutKeyEveryRequestIsANewOrder() throws Exception {
        String body = """
                {"customerEmail": "ada@example.com", "amountCents": 1999}
                """;
        placeOrder(body).andExpect(status().isCreated());
        placeOrder(body).andExpect(status().isCreated());

        assertThat(orderCount()).isEqualTo(2);
    }

    @Test
    void malformedKeyIsRejectedWith400() throws Exception {
        String body = """
                {"customerEmail": "ada@example.com", "amountCents": 1999}
                """;
        placeOrder(body, "has spaces").andExpect(status().isBadRequest());
        placeOrder(body, "x".repeat(201)).andExpect(status().isBadRequest());

        assertThat(orderCount()).isZero();
    }

    private ResultActions placeOrder(String body) throws Exception {
        return mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions placeOrder(String body, String idempotencyKey) throws Exception {
        return mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", idempotencyKey).content(body));
    }

    private UUID idOf(ResultActions result) throws Exception {
        return UUID.fromString(JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id"));
    }

    private long orderCount() {
        return jdbc.queryForObject("SELECT count(*) FROM orders", Long.class);
    }
}
