package com.aadil.shopqueue.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

class OptimisticRetryTest {

    @Test
    void returnsAsSoonAsAnAttemptWins() {
        AtomicInteger calls = new AtomicInteger();

        String result = OptimisticRetry.run(5, () -> {
            if (calls.incrementAndGet() < 3) {
                throw new ObjectOptimisticLockingFailureException("Product", "id");
            }
            return "won";
        });

        assertThat(result).isEqualTo("won");
        assertThat(calls).hasValue(3);
    }

    @Test
    void givesUpAfterMaxAttempts() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> OptimisticRetry.run(4, () -> {
            calls.incrementAndGet();
            throw new OptimisticLockingFailureException("lost again");
        })).isInstanceOf(OptimisticLockingFailureException.class);
        assertThat(calls).hasValue(4);
    }

    @Test
    void otherFailuresAreNotRetried() {
        AtomicInteger calls = new AtomicInteger();

        assertThatThrownBy(() -> OptimisticRetry.run(5, () -> {
            calls.incrementAndGet();
            throw new IllegalStateException("out of stock");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(calls).hasValue(1);
    }

    @Test
    void needsAtLeastOneAttempt() {
        assertThatThrownBy(() -> OptimisticRetry.run(0, () -> "x")).isInstanceOf(IllegalArgumentException.class);
    }
}
