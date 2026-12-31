package com.xiaofandianshang.mall.dto;

public record OrderItemResponse(
        Long id,
        Long productId,
        String productTitle,
        String imageUrl,
        Long unitPriceCents,
        Integer qty,
        Long subtotalCents,
        boolean reviewed
) {
}
