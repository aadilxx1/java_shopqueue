package com.aadil.shopqueue.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Wiring and error handling only. No database needed. */
class OrderSweeperConfigurationTest {

    private final OrderService service = mock(OrderService.class);

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(OrderSweeper.class)
            .withBean(OrderService.class, () -> service)
            .withPropertyValues("shopqueue.orders.sweeper.interval=1h");

    @Test
    void sweeperIsOnByDefault() {
        context.run(ctx -> assertThat(ctx).hasSingleBean(OrderSweeper.class));
    }

    @Test
    void sweeperCanBeDisabled() {
        context.withPropertyValues("shopqueue.orders.sweeper.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(OrderSweeper.class));
    }

    @Test
    void settingsArePassedToService() {
        context.withPropertyValues("shopqueue.orders.sweeper.stale-after=15m",
                "shopqueue.orders.sweeper.max-redrives=5", "shopqueue.orders.sweeper.batch-size=20").run(ctx -> {
            ctx.getBean(OrderSweeper.class).sweep();
            verify(service).redriveStale(Duration.ofMinutes(15), 5, 20);
        });
    }

    @Test
    void failedRunDoesNotPropagate() {
        when(service.redriveStale(any(), anyInt(), anyInt())).thenThrow(new RuntimeException("database down"));
        context.run(ctx ->
                assertThatCode(() -> ctx.getBean(OrderSweeper.class).sweep()).doesNotThrowAnyException());
    }
}
