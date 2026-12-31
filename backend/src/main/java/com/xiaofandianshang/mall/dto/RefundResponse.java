package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

public record RefundResponse(
        Long id,
        String refundNo,
        Long orderId,
        String orderNo,
        Long userId,
        String username,
        Long amountCents,
        String reason,
        String description,
        String status,
        String reply,
        String rejectReason,
        Long operatorId,
        LocalDateTime reviewedAt,
        String wxRefundId,
        String failReason,
        String failCode,
        Integer retryCount,
        String preRefundOrderStatus,
        LocalDateTime refundedAt,
        LocalDateTime createdAt
) {
}
