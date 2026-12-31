package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;
import java.util.List;

public record ReviewResponse(
        Long id,
        Long orderId,
        Long userId,
        Long productId,
        String productName,
        String productImageUrl,
        Integer rating,
        String content,
        String nickname,
        List<String> images,
        LocalDateTime createdAt
) {
}
