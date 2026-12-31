package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;
import java.util.List;

public record OrderResponse(
        Long id,
        String orderNo,
        Long userId,
        String username,
        Long totalAmountCents,
        String status,
        String shippingAddress,
        String receiverName,
        String receiverPhone,
        String paymentMethod,
        LocalDateTime createdAt,
        LocalDateTime paidAt,
        LocalDateTime shippedAt,
        LocalDateTime completedAt,
        LocalDateTime cancelledAt,
        LocalDateTime refundedAt,
        List<OrderItemResponse> items
) {
}
