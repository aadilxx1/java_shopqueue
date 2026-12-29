package com.aadil.shopqueue.order;

import java.time.Instant;
import java.util.UUID;

public record OrderResponse(
        UUID id,
        UUID customerId,
        String customerEmail,
        long amountCents,
        UUID productId,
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

    static OrderResponse from(ShopOrder order) {
        return new OrderResponse(
                order.getId(),
                order.getCustomerId(),
                order.getCustomerEmail(),
                order.getAmountCents(),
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
