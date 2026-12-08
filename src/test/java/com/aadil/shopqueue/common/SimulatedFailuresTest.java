package com.aadil.shopqueue.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SimulatedFailuresTest {

    @Test
    void zeroRateNeverFails() {
        SimulatedFailures failures = new SimulatedFailures(0.0);
        assertThat(IntStream.range(0, 1000).noneMatch(i -> failures.shouldFail())).isTrue();
    }

    @Test
    void fullRateAlwaysFails() {
        SimulatedFailures failures = new SimulatedFailures(1.0);
        assertThat(IntStream.range(0, 1000).allMatch(i -> failures.shouldFail())).isTrue();
    }

    @Test
    void failNextFailsExactlyThatManyCalls() {
        SimulatedFailures failures = new SimulatedFailures(0.0);
        failures.failNext(2);

        assertThat(failures.shouldFail()).isTrue();
        assertThat(failures.shouldFail()).isTrue();
        assertThat(failures.shouldFail()).isFalse();
    }

    @Test
    void resetCancelsForcedFailures() {
        SimulatedFailures failures = new SimulatedFailures(0.0);
        failures.failNext(5);
        failures.reset();

        assertThat(failures.shouldFail()).isFalse();
    }

    @Test
    void rateOutsideZeroToOneIsRejected() {
        assertThatThrownBy(() -> new SimulatedFailures(-0.1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SimulatedFailures(1.1)).isInstanceOf(IllegalArgumentException.class);
    }
}
