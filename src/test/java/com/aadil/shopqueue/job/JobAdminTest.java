package com.aadil.shopqueue.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aadil.shopqueue.PostgresIntegrationTest;
import com.aadil.shopqueue.security.AuthRequests;
import com.aadil.shopqueue.security.AuthService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.web.context.WebApplicationContext;

/**
 * Admin endpoints: listing jobs by status/type and retrying FAILED ones. Every request is
 * made as the admin account from config, with a real login token.
 */
class JobAdminTest extends PostgresIntegrationTest {

    private final MockMvc mvc;
    private final JobService service;
    private final JdbcTemplate jdbc;

    @Autowired
    JobAdminTest(WebApplicationContext context, AuthService auth, JobService service, JdbcTemplate jdbc) {
        String adminToken = auth.login(new AuthRequests.Login(ADMIN_EMAIL, ADMIN_PASSWORD)).accessToken();
        this.mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(get("/").header("Authorization", "Bearer " + adminToken))
                .build();
        this.service = service;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void cleanTable() {
        jdbc.update("TRUNCATE jobs");
    }

    // --- listing ---------------------------------------------------------

    @Test
    void listFiltersByStatus() throws Exception {
        UUID failed = failedJob("CHARGE_PAYMENT");
        enqueue("CHARGE_PAYMENT");

        mvc.perform(get("/api/admin/jobs").param("status", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(failed.toString()))
                .andExpect(jsonPath("$[0].lastError").value("card declined"));
    }

    @Test
    void listFiltersByStatusAndType() throws Exception {
        failedJob("CHARGE_PAYMENT");
        UUID email = failedJob("SEND_ORDER_EMAIL");

        mvc.perform(get("/api/admin/jobs").param("status", "FAILED").param("type", "SEND_ORDER_EMAIL"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(email.toString()));
    }

    @Test
    void listWithoutFiltersReturnsEverythingNewestFirst() throws Exception {
        UUID older = enqueue("CHARGE_PAYMENT");
        UUID newer = enqueue("CHARGE_PAYMENT");
        jdbc.update("ALTER TABLE jobs DISABLE TRIGGER jobs_set_updated_at");
        try {
            jdbc.update("UPDATE jobs SET updated_at = now() - interval '1 hour' WHERE id = ?", older);
        } finally {
            jdbc.update("ALTER TABLE jobs ENABLE TRIGGER jobs_set_updated_at");
        }

        mvc.perform(get("/api/admin/jobs"))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(newer.toString()))
                .andExpect(jsonPath("$[1].id").value(older.toString()));
    }

    @Test
    void listRespectsLimit() throws Exception {
        for (int i = 0; i < 5; i++) {
            enqueue("CHARGE_PAYMENT");
        }

        mvc.perform(get("/api/admin/jobs").param("limit", "3")).andExpect(jsonPath("$", hasSize(3)));
        assertThat(service.list(null, null, null)).hasSize(5);
    }

    @Test
    void invalidListParametersAreRejectedWith400() throws Exception {
        mvc.perform(get("/api/admin/jobs").param("status", "EXPLODED")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/jobs").param("limit", "0")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/jobs").param("limit", "201")).andExpect(status().isBadRequest());
    }

    // --- retry -----------------------------------------------------------

    @Test
    void retryPutsFailedJobBackWithFreshAttempts() throws Exception {
        UUID id = failedJob("CHARGE_PAYMENT");

        mvc.perform(post("/api/admin/jobs/{id}/retry", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attempts").value(0))
                .andExpect(jsonPath("$.lastError").value("card declined"));
    }

    @Test
    void retriedJobIsClaimedAndCanSucceed() {
        UUID id = failedJob("CHARGE_PAYMENT");
        service.retry(id);

        List<JobResponse> claimed = service.claim(new JobRequests.Claim("worker-2", List.of("CHARGE_PAYMENT"), 10));

        assertThat(claimed).extracting(JobResponse::id).containsExactly(id);
        assertThat(claimed.getFirst().attempts()).isEqualTo(1);
        service.complete(id, "worker-2");
        assertThat(service.get(id).status()).isEqualTo(JobStatus.SUCCEEDED);
    }

    @Test
    void onlyFailedJobsCanBeRetried() throws Exception {
        UUID pending = enqueue("CHARGE_PAYMENT");
        UUID running = enqueue("SEND_ORDER_EMAIL");
        service.claim(new JobRequests.Claim("worker-1", List.of("SEND_ORDER_EMAIL"), 1));
        UUID succeeded = enqueue("NOTIFY_WAREHOUSE");
        service.claim(new JobRequests.Claim("worker-1", List.of("NOTIFY_WAREHOUSE"), 1));
        service.complete(succeeded, "worker-1");

        for (UUID id : List.of(pending, running, succeeded)) {
            mvc.perform(post("/api/admin/jobs/{id}/retry", id))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("only FAILED")));
        }
        assertThat(service.get(running).lockedBy()).as("a running job is left alone").isEqualTo("worker-1");
    }

    @Test
    void retryUnknownJobIs404() throws Exception {
        mvc.perform(post("/api/admin/jobs/{id}/retry", UUID.randomUUID())).andExpect(status().isNotFound());
    }

    // --- helpers ---------------------------------------------------------

    private UUID enqueue(String type) {
        return service.enqueue(new JobRequests.Enqueue(type, null, null, 1, null)).job().id();
    }

    /** A job that used its only attempt and failed for good. */
    private UUID failedJob(String type) {
        UUID id = enqueue(type);
        service.claim(new JobRequests.Claim("worker-1", List.of(type), 1));
        service.fail(id, "worker-1", "card declined");
        assertThat(service.get(id).status()).isEqualTo(JobStatus.FAILED);
        return id;
    }
}
