package com.aadil.shopqueue.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Who may call what, with real tokens: every caller type against every protected area,
 * plus tokens that must be refused (garbage, expired, forged, wrong issuer).
 */
@AutoConfigureMockMvc
class SecurityRulesTest extends PostgresIntegrationTest {

    private static final String CLAIM = """
            {"workerId": "worker-1", "types": ["CHARGE_PAYMENT"], "limit": 1}
            """;

    private final MockMvc mvc;
    private final AuthService auth;
    private final JdbcTemplate jdbc;
    private String customerToken;
    private String adminToken;

    @Autowired
    SecurityRulesTest(MockMvc mvc, AuthService auth, JdbcTemplate jdbc) {
        this.mvc = mvc;
        this.auth = auth;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void logIn() {
        jdbc.update("DELETE FROM customers WHERE email <> ?", ADMIN_EMAIL);
        jdbc.update("TRUNCATE jobs");
        auth.register(new AuthRequests.Register("ada@example.com", "correct-horse-battery"));
        customerToken = auth.login(new AuthRequests.Login("ada@example.com", "correct-horse-battery")).accessToken();
        adminToken = auth.login(new AuthRequests.Login(ADMIN_EMAIL, ADMIN_PASSWORD)).accessToken();
    }

    // --- job queue API: services only --------------------------------------

    @Test
    void jobApiNeedsTheServiceToken() throws Exception {
        mvc.perform(claim()).andExpect(status().isUnauthorized());
        mvc.perform(claim().header("X-Service-Token", "wrong-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
        mvc.perform(claim().header("Authorization", "Bearer " + customerToken)).andExpect(status().isForbidden());
        mvc.perform(claim().header("Authorization", "Bearer " + adminToken)).andExpect(status().isForbidden());

        mvc.perform(claim().header("X-Service-Token", SERVICE_TOKEN)).andExpect(status().isOk());
    }

    // --- admin API: ADMIN only ----------------------------------------------

    @Test
    void adminApiNeedsTheAdminRole() throws Exception {
        mvc.perform(get("/api/admin/jobs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/jobs").header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
        mvc.perform(get("/api/admin/jobs").header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/admin/jobs").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    // --- orders API: logged-in customers and admins ---------------------------

    @Test
    void ordersApiNeedsALoggedInCustomerOrAdmin() throws Exception {
        UUID unknown = UUID.randomUUID();
        mvc.perform(get("/api/orders/{id}", unknown)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/orders/{id}", unknown).header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/orders/{id}", unknown).header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/orders/{id}", unknown).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    // --- public and unknown paths ------------------------------------------

    @Test
    void healthIsPublicAndUnknownPathsAreDenied() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/api/something-else")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/something-else").header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden());
    }

    // --- tokens that must be refused ------------------------------------------

    @Test
    void garbageTokenIsRefused() throws Exception {
        expectRefused("not-a-jwt");
    }

    @Test
    void expiredTokenIsRefused() throws Exception {
        Instant longAgo = Instant.now().minus(Duration.ofHours(2));
        expectRefused(sign(JWT_SECRET, "shopqueue", longAgo, longAgo.plus(Duration.ofHours(1))));
    }

    @Test
    void tokenSignedWithAnotherSecretIsRefused() throws Exception {
        Instant now = Instant.now();
        expectRefused(sign("an-attackers-secret-that-is-long-enough-0123", "shopqueue", now, now.plusSeconds(3600)));
    }

    @Test
    void tokenFromAnotherIssuerIsRefused() throws Exception {
        Instant now = Instant.now();
        expectRefused(sign(JWT_SECRET, "someone-else", now, now.plusSeconds(3600)));
    }

    @Test
    void ourOwnSignedTokenIsAccepted() throws Exception {
        // Control for the tests above: same helper, valid inputs, so a refusal there is the token's fault.
        Instant now = Instant.now();
        mvc.perform(get("/api/admin/jobs").header("Authorization",
                        "Bearer " + sign(JWT_SECRET, "shopqueue", now, now.plusSeconds(3600))))
                .andExpect(status().isOk());
    }

    // --- helpers ---------------------------------------------------------

    private static MockHttpServletRequestBuilder claim() {
        return post("/api/jobs/claim").contentType(MediaType.APPLICATION_JSON).content(CLAIM);
    }

    private void expectRefused(String token) throws Exception {
        mvc.perform(get("/api/admin/jobs").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.status").value(401));
    }

    /** An ADMIN token with the given secret, issuer and lifetime. */
    private static String sign(String secret, String issuer, Instant issuedAt, Instant expiresAt) {
        var key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(UUID.randomUUID().toString())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("email", "admin@test.local")
                .claim("roles", List.of("ADMIN"))
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }
}
