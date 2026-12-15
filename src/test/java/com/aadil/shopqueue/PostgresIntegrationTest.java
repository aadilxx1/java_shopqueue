package com.aadil.shopqueue;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base class for integration tests. Starts one real PostgreSQL container shared
 * by all subclasses (singleton pattern), so SKIP LOCKED and friends behave exactly
 * as in production.
 *
 * <p>Security secrets and an admin account come from the constants below.
 *
 * <p>The scheduled reaper and order sweeper are off so they can't act on jobs and
 * orders that tests deliberately make stale; tests that need them override the property.
 */
@SpringBootTest
@TestPropertySource(properties = {
        "shopqueue.reaper.enabled=false",
        "shopqueue.orders.sweeper.enabled=false",
        "shopqueue.security.jwt.secret=" + PostgresIntegrationTest.JWT_SECRET,
        "shopqueue.security.service-token=" + PostgresIntegrationTest.SERVICE_TOKEN,
        "shopqueue.security.admin.email=" + PostgresIntegrationTest.ADMIN_EMAIL,
        "shopqueue.security.admin.password=" + PostgresIntegrationTest.ADMIN_PASSWORD})
public abstract class PostgresIntegrationTest {

    public static final String JWT_SECRET = "test-only-jwt-secret-0123456789-abcdefghij";
    public static final String SERVICE_TOKEN = "test-only-service-token-0123456789-abcdefg";
    public static final String ADMIN_EMAIL = "admin@test.local";
    public static final String ADMIN_PASSWORD = "test-admin-password";

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    static {
        POSTGRES.start();
    }
}
