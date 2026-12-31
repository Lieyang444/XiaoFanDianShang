package com.xiaofandianshang.mall.dto;

import java.time.LocalDate;

public record ReconRunResponse(
        LocalDate bizDate,
        int localCount,
        int wechatCount,
        int matchedCount,
        int diffCount,
        int localOnlyCount,
        int wxOnlyCount,
        int amountMismatchCount,
        long durationMs,
        String status
) {
}
