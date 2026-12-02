package com.aadil.shopqueue.job;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Backoff for failed jobs that still have attempts left. The n-th failure waits
 * {@code min(baseDelay * 2^(n-1), maxDelay)}, scaled by a random 50–100% so jobs
 * that failed together (e.g. during a gateway outage) don't all retry at once.
 *
 * @param baseDelay wait after the first failure; 0 retries immediately
 * @param maxDelay  upper bound on any single wait
 */
@ConfigurationProperties("shopqueue.retry")
public record RetryProperties(
        @DefaultValue("5s") Duration baseDelay,
        @DefaultValue("10m") Duration maxDelay) {

    public RetryProperties {
        if (baseDelay.isNegative()) {
            throw new IllegalArgumentException("shopqueue.retry.base-delay must not be negative, was " + baseDelay);
        }
        if (maxDelay.compareTo(baseDelay) < 0) {
            throw new IllegalArgumentException("shopqueue.retry.max-delay (" + maxDelay
                    + ") must be at least base-delay (" + baseDelay + ")");
        }
    }
}
