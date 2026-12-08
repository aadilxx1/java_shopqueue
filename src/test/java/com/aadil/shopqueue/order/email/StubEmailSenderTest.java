package com.aadil.shopqueue.order.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class StubEmailSenderTest {

    private final StubEmailSender sender = new StubEmailSender(new StubEmailProperties(0.0));

    @Test
    void sentEmailsAreKept() {
        sender.send("ada@example.com", "Hi", "Body");

        assertThat(sender.sent()).containsExactly(new StubEmailSender.SentEmail("ada@example.com", "Hi", "Body"));
    }

    @Test
    void forcedFailureSendsNothing() {
        sender.failNextCalls(1);

        assertThatThrownBy(() -> sender.send("ada@example.com", "Hi", "Body"))
                .isInstanceOf(EmailDeliveryException.class);
        assertThat(sender.sent()).isEmpty();
    }

    @Test
    void resetClearsSentEmails() {
        sender.send("ada@example.com", "Hi", "Body");
        sender.reset();

        assertThat(sender.sent()).isEmpty();
    }
}
