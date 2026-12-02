package com.aadil.shopqueue.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

class RetryPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(RetryProperties.class)
    static class Config {
    }

    private final ApplicationContextRunner context = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void defaultsAreFiveSecondsUpToTenMinutes() {
        context.run(ctx -> {
            RetryProperties retry = ctx.getBean(RetryProperties.class);
            assertThat(retry.baseDelay()).isEqualTo(Duration.ofSeconds(5));
            assertThat(retry.maxDelay()).isEqualTo(Duration.ofMinutes(10));
        });
    }

    @Test
    void zeroBaseDelayMeansImmediateRetry() {
        assertThat(new RetryProperties(Duration.ZERO, Duration.ZERO).baseDelay()).isZero();
    }

    @Test
    void negativeBaseDelayIsRejected() {
        assertThatThrownBy(() -> new RetryProperties(Duration.ofSeconds(-1), Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void maxDelayBelowBaseDelayIsRejected() {
        context.withPropertyValues("shopqueue.retry.base-delay=1m", "shopqueue.retry.max-delay=10s")
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
