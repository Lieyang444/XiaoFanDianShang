package com.xiaofandianshang.mall.dto;

public record AdminStatsResponse(
        long userCount,
        long productCount,
        long orderCount,
        long pendingRefundCount,
        long totalSalesCents
) {
}
