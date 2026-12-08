package com.aadil.shopqueue.order.payment;

import com.aadil.shopqueue.common.SimulatedFailures;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * In-memory stand-in for a card processor that can fail on purpose: at random
 * ({@code shopqueue.stubs.payment.failure-rate}), on demand ({@link #failNextCalls}),
 * or by declining large amounts. Remembers payments by idempotency key like a real one.
 */
@Component
@EnableConfigurationProperties(StubPaymentProperties.class)
public class StubPaymentGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(StubPaymentGateway.class);

    private final StubPaymentProperties properties;
    private final SimulatedFailures failures;
    private final Map<String, String> paymentsByKey = new ConcurrentHashMap<>();

    public StubPaymentGateway(StubPaymentProperties properties) {
        this.properties = properties;
        this.failures = new SimulatedFailures(properties.failureRate());
    }

    @Override
    public String charge(String idempotencyKey, long amountCents) {
        if (failures.shouldFail()) {
            throw new PaymentUnavailableException("Payment gateway timed out (simulated)");
        }
        String existing = paymentsByKey.get(idempotencyKey);
        if (existing != null) {
            log.info("Payment gateway: replayed {} for key {}, no new charge", existing, idempotencyKey);
            return existing;
        }
        if (amountCents > properties.declineAboveCents()) {
            throw new PaymentDeclinedException("Card declined: " + amountCents
                    + " cents is over the " + properties.declineAboveCents() + " cent limit (simulated)");
        }
        String paymentId = paymentsByKey.computeIfAbsent(idempotencyKey,
                key -> "pay_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        log.info("Payment gateway: charged {} cents as {} (key {})", amountCents, paymentId, idempotencyKey);
        return paymentId;
    }

    /** The next {@code count} charges fail as if the gateway were down. */
    public void failNextCalls(int count) {
        failures.failNext(count);
    }

    /** Distinct charges made; replays of the same idempotency key don't count. */
    public int chargeCount() {
        return paymentsByKey.size();
    }

    public void reset() {
        failures.reset();
        paymentsByKey.clear();
    }
}
