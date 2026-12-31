package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

public record PaymentResponse(
        Long id,
        Long orderId,
        String orderNo,
        String transactionId,
        Long amountCents,
        String payChannel,
        String status,
        LocalDateTime paidAt,
        LocalDateTime createdAt
) {
}
