package com.aadil.shopqueue.order;

import com.aadil.shopqueue.client.QueuedJob;
import com.aadil.shopqueue.worker.JobHandler;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class NotifyWarehouseHandler implements JobHandler {

    private final OrderService orders;
    private final WarehouseNotifier warehouse;

    NotifyWarehouseHandler(OrderService orders, WarehouseNotifier warehouse) {
        this.orders = orders;
        this.warehouse = warehouse;
    }

    @Override
    public String type() {
        return OrderJobs.NOTIFY_WAREHOUSE;
    }

    @Override
    public void handle(QueuedJob job) {
        UUID orderId = OrderJobs.orderId(job);
        ShopOrder order = orders.require(orderId);
        if (order.getWarehouseNotifiedAt() != null) {
            return;
        }
        warehouse.orderPaid(order);
        orders.recordWarehouseNotified(orderId);
    }
}
