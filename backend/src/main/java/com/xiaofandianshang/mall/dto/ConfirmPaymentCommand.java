package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

public record ConfirmPaymentCommand(
        String orderNo,
        String transactionId,
        Long amountCents,
        LocalDateTime paidAt,
        String rawCallback
) {
}
