package com.xiaofandianshang.mall.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record ReconDiffResponse(
        Long id,
        LocalDate bizDate,
        String transactionId,
        String orderNo,
        String diffType,
        Long localAmountCents,
        Long wxAmountCents,
        String status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
