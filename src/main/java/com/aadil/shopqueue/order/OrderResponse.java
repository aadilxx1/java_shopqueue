package com.aadil.shopqueue.order;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        UUID customerId,
        String customerEmail,
        long amountCents,
        List<OrderItemResponse> items,
        /** Deprecated: set only for one-line orders. Use {@code items}. */
        UUID productId,
        /** Deprecated: set only for one-line orders. Use {@code items}. */
        Integer quantity,
        OrderStatus status,
        String paymentId,
        String failureReason,
        String invoiceNumber,
        Instant emailSentAt,
        Instant invoiceGeneratedAt,
        Instant warehouseNotifiedAt,
        String idempotencyKey,
        int redriveCount,
        Instant createdAt,
        Instant updatedAt) {

    /** @param items the order's lines; empty for an amount-only order */
    static OrderResponse from(ShopOrder order, List<OrderItem> items) {
        return new OrderResponse(
                order.getId(),
                order.getCustomerId(),
                order.getCustomerEmail(),
                order.getAmountCents(),
                items.stream().map(OrderItemResponse::from).toList(),
                order.getProductId(),
                order.getQuantity(),
                order.getStatus(),
                order.getPaymentId(),
                order.getFailureReason(),
                order.getInvoiceNumber(),
                order.getEmailSentAt(),
                order.getInvoiceGeneratedAt(),
                order.getWarehouseNotifiedAt(),
                order.getIdempotencyKey(),
                order.getRedriveCount(),
                order.getCreatedAt(),
                order.getUpdatedAt());
    }
}
