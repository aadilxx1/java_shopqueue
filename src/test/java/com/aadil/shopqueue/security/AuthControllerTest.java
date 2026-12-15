package com.aadil.shopqueue.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Registration and login over HTTP, with real BCrypt hashes and real tokens. */
@AutoConfigureMockMvc
class AuthControllerTest extends PostgresIntegrationTest {

    private final MockMvc mvc;
    private final JdbcTemplate jdbc;

    @Autowired
    AuthControllerTest(MockMvc mvc, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void removeCustomers() {
        // Keep the admin account created at startup; other test classes log in with it.
        jdbc.update("DELETE FROM customers WHERE email <> ?", ADMIN_EMAIL);
    }

    // --- register --------------------------------------------------------

    @Test
    void registerCreatesACustomerWithAHashedPassword() throws Exception {
        register("ada@example.com", "correct-horse-battery")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.email").value("ada@example.com"))
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        String hash = jdbc.queryForObject("SELECT password_hash FROM customers WHERE email = 'ada@example.com'",
                String.class);
        assertThat(hash).startsWith("$2").doesNotContain("correct-horse-battery");
    }

    @Test
    void emailIsNormalizedSoCaseVariantsAreTheSameAccount() throws Exception {
        register("Ada@Example.COM", "correct-horse-battery")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("ada@example.com"));

        register("ada@example.com", "another-password")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void registeringCannotMakeAnAdmin() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email": "mallory@example.com", "password": "correct-horse-battery", "role": "ADMIN"}
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("CUSTOMER"));
    }

    @Test
    void invalidRegistrationsAreRejectedWith400() throws Exception {
        register("not-an-email", "correct-horse-battery").andExpect(status().isBadRequest());
        register("ada@example.com", "short").andExpect(status().isBadRequest());
        register("ada@example.com", "x".repeat(73)).andExpect(status().isBadRequest()); // over BCrypt's 72 bytes
        register("", "correct-horse-battery").andExpect(status().isBadRequest());

        assertThat(customerCount()).isZero();
    }

    // --- login -----------------------------------------------------------

    @Test
    void loginReturnsABearerTokenThatWorks() throws Exception {
        register("ada@example.com", "correct-horse-battery");

        String body = login("ada@example.com", "correct-horse-battery")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(3600))
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.accessToken");

        // Authenticated now: an unknown order is a 404, not a 401.
        mvc.perform(get("/api/orders/{id}", UUID.randomUUID()).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void loginIgnoresEmailCase() throws Exception {
        register("ada@example.com", "correct-horse-battery");

        login("ADA@example.com", "correct-horse-battery").andExpect(status().isOk());
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSame401() throws Exception {
        register("ada@example.com", "correct-horse-battery");

        String wrongPassword = login("ada@example.com", "wrong-password")
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        String unknownEmail = login("nobody@example.com", "correct-horse-battery")
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        String detail = JsonPath.read(wrongPassword, "$.detail");
        assertThat(detail).isEqualTo("Invalid email or password");
        assertThat((String) JsonPath.read(unknownEmail, "$.detail")).isEqualTo(detail);
    }

    @Test
    void bootstrappedAdminCanLogIn() throws Exception {
        String body = login(ADMIN_EMAIL, ADMIN_PASSWORD).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.accessToken");

        mvc.perform(get("/api/admin/jobs").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    // --- helpers ---------------------------------------------------------

    private ResultActions register(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password)));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password)));
    }

    private long customerCount() {
        return jdbc.queryForObject("SELECT count(*) FROM customers WHERE email <> ?", Long.class, ADMIN_EMAIL);
    }
}
