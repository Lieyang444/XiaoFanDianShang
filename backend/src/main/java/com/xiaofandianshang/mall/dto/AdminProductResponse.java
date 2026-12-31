package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;
import java.util.List;

public record AdminProductResponse(
        Long id,
        Long categoryId,
        String categoryName,
        String title,
        String subtitle,
        String description,
        String coverUrl,
        List<String> detailImages,
        Long priceCents,
        Integer stock,
        Integer stockAlert,
        boolean lowStock,
        String status,
        Integer sortWeight,
        Integer sales,
        Long createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
