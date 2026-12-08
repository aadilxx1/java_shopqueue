package com.aadil.shopqueue.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Stand-in for telling the warehouse system to pick and ship a paid order. */
@Component
class WarehouseNotifier {

    private static final Logger log = LoggerFactory.getLogger(WarehouseNotifier.class);

    void orderPaid(ShopOrder order) {
        log.info("Warehouse notified: ship order {}", order.getId());
    }
}
