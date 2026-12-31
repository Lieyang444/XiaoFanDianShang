package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

public record StockLogResponse(
        Long id,
        Long productId,
        Integer beforeStock,
        Integer afterStock,
        Integer delta,
        Long operatorId,
        String operatorName,
        String reason,
        LocalDateTime createdAt
) {
}
