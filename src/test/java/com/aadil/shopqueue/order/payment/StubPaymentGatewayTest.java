package com.aadil.shopqueue.order.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class StubPaymentGatewayTest {

    private final StubPaymentGateway gateway = new StubPaymentGateway(new StubPaymentProperties(0.0, 10_000));

    @Test
    void sameKeyChargesOnceAndReturnsSamePaymentId() {
        String first = gateway.charge("order-1", 500);
        String second = gateway.charge("order-1", 500);

        assertThat(first).startsWith("pay_").isEqualTo(second);
        assertThat(gateway.chargeCount()).isEqualTo(1);
    }

    @Test
    void differentKeysAreDifferentCharges() {
        assertThat(gateway.charge("order-1", 500)).isNotEqualTo(gateway.charge("order-2", 500));
        assertThat(gateway.chargeCount()).isEqualTo(2);
    }

    @Test
    void amountsOverTheLimitAreDeclined() {
        assertThatThrownBy(() -> gateway.charge("order-1", 10_001)).isInstanceOf(PaymentDeclinedException.class);
        assertThat(gateway.charge("order-2", 10_000)).startsWith("pay_");
    }

    @Test
    void forcedFailuresLookLikeAnOutageAndDontCharge() {
        gateway.failNextCalls(1);

        assertThatThrownBy(() -> gateway.charge("order-1", 500)).isInstanceOf(PaymentUnavailableException.class);
        assertThat(gateway.chargeCount()).isZero();
        assertThat(gateway.charge("order-1", 500)).startsWith("pay_");
    }

    @Test
    void failureRateComesFromProperties() {
        StubPaymentGateway alwaysDown = new StubPaymentGateway(new StubPaymentProperties(1.0, 10_000));

        assertThatThrownBy(() -> alwaysDown.charge("order-1", 500)).isInstanceOf(PaymentUnavailableException.class);
    }
}
