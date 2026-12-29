package com.aadil.shopqueue.order;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderItemRepository extends JpaRepository<OrderItem, OrderItem.Key> {

    @Modifying
    @Query(value = """
            INSERT INTO order_items (order_id, line_no, product_id, quantity, unit_price_cents)
            VALUES (:orderId, :lineNo, :productId, :quantity, :unitPriceCents)
            """, nativeQuery = true)
    int insert(@Param("orderId") UUID orderId,
               @Param("lineNo") int lineNo,
               @Param("productId") UUID productId,
               @Param("quantity") int quantity,
               @Param("unitPriceCents") long unitPriceCents);

    @Query(value = "SELECT * FROM order_items WHERE order_id = :orderId ORDER BY line_no", nativeQuery = true)
    List<OrderItem> findByOrder(@Param("orderId") UUID orderId);
}
