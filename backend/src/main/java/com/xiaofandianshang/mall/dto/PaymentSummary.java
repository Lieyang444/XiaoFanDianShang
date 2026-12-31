package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

public record PaymentSummary(
        String transactionId,
        String payChannel,
        String status,
        LocalDateTime paidAt
) {
}
