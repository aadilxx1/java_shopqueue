package com.aadil.shopqueue.order.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param failureRate       chance (0.0–1.0) that a call fails as if the gateway were down
 * @param declineAboveCents charges above this amount are declined (default $10,000)
 */
@ConfigurationProperties("shopqueue.stubs.payment")
public record StubPaymentProperties(
        @DefaultValue("0.0") double failureRate,
        @DefaultValue("1000000") long declineAboveCents) {
}
