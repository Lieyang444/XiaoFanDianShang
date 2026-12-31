package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

/**
 * 买家商品列表项（不包含库存预警、排序权重等运营字段）。
 */
public record ProductResponse(
        Long id,
        Long categoryId,
        String categoryName,
        String title,
        String subtitle,
        String coverUrl,
        Long priceCents,
        Integer stock,
        boolean soldOut,
        Integer sales,
        LocalDateTime createdAt
) {
}
