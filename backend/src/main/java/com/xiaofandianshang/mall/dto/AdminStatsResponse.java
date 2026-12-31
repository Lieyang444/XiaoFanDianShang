package com.xiaofandianshang.mall.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record AdminStatsResponse(
        long userCount,
        long productCount,
        long orderCount,
        long pendingRefundCount,
        long totalSalesCents,
        OverviewMetrics today,
        OverviewMetrics last7Days,
        long abnormalOrderCount,
        long openReconDiffCount,
        long failedRefundCount,
        long zeroStockProductCount
) {

    public record OverviewMetrics(
            LocalDateTime startAt,
            LocalDateTime endAt,
            long orderCount,
            long paidOrderCount,
            long paidGmvCents,
            BigDecimal payConversionRate,
            long refundedOrderCount,
            BigDecimal refundRate
    ) {
    }
}
