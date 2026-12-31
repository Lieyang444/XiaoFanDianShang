package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

public record OrderResponse(
        Long id,
        String orderNo,
        Long userId,
        String username,
        Long totalAmountCents,
        String status,
        String receiverAddress,
        String receiverName,
        String receiverPhone,
        String remark,
        LocalDateTime expiresAt,
        String shippingCompany,
        String shippingNo,
        boolean abnormalFlag,
        String abnormalReason,
        String paymentMethod,
        LocalDateTime createdAt,
        LocalDateTime paidAt,
        LocalDateTime shippedAt,
        LocalDateTime completedAt,
        LocalDateTime cancelledAt,
        LocalDateTime refundedAt,
        PaymentSummary payment,
        java.util.List<OrderItemResponse> items
) {
}
