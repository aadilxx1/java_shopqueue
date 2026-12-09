package com.aadil.shopqueue.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically re-drives orders stuck in PLACED or PAID (see
 * {@link OrderService#redriveStale}). Turn off with {@code shopqueue.orders.sweeper.enabled=false}.
 */
@Component
@EnableScheduling
@EnableConfigurationProperties(OrderSweeperProperties.class)
@ConditionalOnProperty(prefix = "shopqueue.orders.sweeper", name = "enabled", havingValue = "true",
        matchIfMissing = true)
class OrderSweeper {

    private static final Logger log = LoggerFactory.getLogger(OrderSweeper.class);

    private final OrderService orders;
    private final OrderSweeperProperties properties;

    OrderSweeper(OrderService orders, OrderSweeperProperties properties) {
        this.orders = orders;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${shopqueue.orders.sweeper.interval:1m}",
            initialDelayString = "${shopqueue.orders.sweeper.interval:1m}")
    void sweep() {
        try {
            orders.redriveStale(properties.staleAfter(), properties.maxRedrives(), properties.batchSize());
        } catch (RuntimeException e) {
            // Never let one bad run (e.g. database blip) kill the schedule.
            log.error("Order sweep failed; will retry in {}", properties.interval(), e);
        }
    }
}
