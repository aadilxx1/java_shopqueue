package com.aadil.shopqueue.order.email;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param failureRate chance (0.0–1.0) that a send fails as if the mail server were down */
@ConfigurationProperties("shopqueue.stubs.email")
public record StubEmailProperties(@DefaultValue("0.0") double failureRate) {
}
