package com.xiaofandianshang.mall.dto;

public record OrderItemResponse(
        Long id,
        Long productId,
        String productName,
        String imageUrl,
        Long priceCents,
        Integer quantity,
        boolean reviewed
) {
}
