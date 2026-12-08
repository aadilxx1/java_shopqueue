package com.aadil.shopqueue.order.email;

import com.aadil.shopqueue.common.SimulatedFailures;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Logs emails instead of sending them, keeps them for inspection, and can fail on
 * purpose ({@code shopqueue.stubs.email.failure-rate} or {@link #failNextCalls}).
 */
@Component
@EnableConfigurationProperties(StubEmailProperties.class)
public class StubEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(StubEmailSender.class);

    public record SentEmail(String to, String subject, String body) {
    }

    private final SimulatedFailures failures;
    private final List<SentEmail> sent = new CopyOnWriteArrayList<>();

    public StubEmailSender(StubEmailProperties properties) {
        this.failures = new SimulatedFailures(properties.failureRate());
    }

    @Override
    public void send(String to, String subject, String body) {
        if (failures.shouldFail()) {
            throw new EmailDeliveryException("SMTP server unavailable (simulated)");
        }
        sent.add(new SentEmail(to, subject, body));
        log.info("Email to {}: {}", to, subject);
    }

    /** The next {@code count} sends fail as if the mail server were down. */
    public void failNextCalls(int count) {
        failures.failNext(count);
    }

    public List<SentEmail> sent() {
        return List.copyOf(sent);
    }

    public void reset() {
        failures.reset();
        sent.clear();
    }
}
