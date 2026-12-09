package com.aadil.shopqueue.order;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param enabled     on by default: stuck orders get re-driven wherever the app runs
 * @param interval    how often to look for stuck orders
 * @param staleAfter  a PLACED or PAID order with no update for this long counts as stuck;
 *                    keep it well above a job's full retry schedule (5 attempts at the
 *                    default backoff finish in under 2 minutes)
 * @param maxRedrives after this many redrives an order is left alone and logged for a human
 * @param batchSize   most orders redriven per run
 */
@ConfigurationProperties("shopqueue.orders.sweeper")
public record OrderSweeperProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("1m") Duration interval,
        @DefaultValue("10m") Duration staleAfter,
        @DefaultValue("3") int maxRedrives,
        @DefaultValue("100") int batchSize) {
}
