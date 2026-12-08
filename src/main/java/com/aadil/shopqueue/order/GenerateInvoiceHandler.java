package com.aadil.shopqueue.order;

import com.aadil.shopqueue.client.QueuedJob;
import com.aadil.shopqueue.worker.JobHandler;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class GenerateInvoiceHandler implements JobHandler {

    private final OrderService orders;
    private final InvoiceGenerator invoices;

    GenerateInvoiceHandler(OrderService orders, InvoiceGenerator invoices) {
        this.orders = orders;
        this.invoices = invoices;
    }

    @Override
    public String type() {
        return OrderJobs.GENERATE_INVOICE_PDF;
    }

    @Override
    public void handle(QueuedJob job) {
        UUID orderId = OrderJobs.orderId(job);
        ShopOrder order = orders.require(orderId);
        if (order.getInvoiceGeneratedAt() != null) {
            return;
        }
        orders.recordInvoice(orderId, invoices.generate(order));
    }
}
