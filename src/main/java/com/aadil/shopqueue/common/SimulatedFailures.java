package com.aadil.shopqueue.common;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Decides when a stubbed external service should fail: at random with
 * {@code failureRate}, or deterministically for the next N calls (for tests and demos).
 */
public final class SimulatedFailures {

    private final double failureRate;
    private final AtomicInteger forced = new AtomicInteger();

    /** @param failureRate chance from 0.0 (never) to 1.0 (always) that a call fails */
    public SimulatedFailures(double failureRate) {
        if (failureRate < 0.0 || failureRate > 1.0) {
            throw new IllegalArgumentException("failure rate must be between 0.0 and 1.0, was " + failureRate);
        }
        this.failureRate = failureRate;
    }

    /** Call once per request to the fake service; true means "fail this one". */
    public boolean shouldFail() {
        if (forced.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            return true;
        }
        return failureRate > 0 && ThreadLocalRandom.current().nextDouble() < failureRate;
    }

    /** The next {@code count} calls fail, regardless of the failure rate. */
    public void failNext(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative, was " + count);
        }
        forced.set(count);
    }

    public void reset() {
        forced.set(0);
    }
}
