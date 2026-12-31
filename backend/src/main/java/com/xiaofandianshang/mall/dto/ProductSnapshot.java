package com.xiaofandianshang.mall.dto;

/**
 * 订单模块读取的商品只读快照。
 */
public record ProductSnapshot(
        Long id,
        String title,
        Long priceCents,
        String status,
        Integer stock,
        String coverUrl
) {
}
