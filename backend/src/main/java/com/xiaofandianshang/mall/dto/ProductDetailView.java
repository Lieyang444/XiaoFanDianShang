package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 买家商品详情视图（在列表字段基础上增加文字详情与详情图）。
 */
public record ProductDetailView(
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
        boolean soldOut,
        Integer sales,
        LocalDateTime createdAt
) {
}
