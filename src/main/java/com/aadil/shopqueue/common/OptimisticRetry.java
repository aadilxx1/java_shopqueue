package com.aadil.shopqueue.common;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.dao.OptimisticLockingFailureException;

/**
 * Re-runs a unit of work when it loses an optimistic-locking race (a {@code @Version}
 * mismatch). Each attempt must start a fresh transaction: a failed one is rollback-only.
 */
public final class OptimisticRetry {

    private OptimisticRetry() {
    }

    /**
     * @param maxAttempts total tries, including the first
     * @throws OptimisticLockingFailureException if every attempt lost its race
     */
    public static <T> T run(int maxAttempts, Supplier<T> work) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1, was " + maxAttempts);
        }
        for (int attempt = 1; ; attempt++) {
            try {
                return work.get();
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= maxAttempts) {
                    throw e;
                }
                pause(attempt);
            }
        }
    }

    /** A few milliseconds, growing and jittered, so the losers don't collide again in lockstep. */
    private static void pause(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(1, 5L * attempt + 2));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while retrying", e);
        }
    }
}
