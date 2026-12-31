package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

public record ReviewResponse(
        Long id,
        Long orderId,
        Long productId,
        String productName,
        String productImageUrl,
        Integer rating,
        String content,
        String nickname,
        LocalDateTime createdAt
) {
}
