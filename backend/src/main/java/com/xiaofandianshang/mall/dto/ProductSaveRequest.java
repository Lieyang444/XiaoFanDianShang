package com.xiaofandianshang.mall.dto;

public record ProductSaveRequest(
        String name,
        String description,
        Long priceCents,
        Integer stock,
        String imageUrl,
        Long categoryId,
        Integer status
) {
}
