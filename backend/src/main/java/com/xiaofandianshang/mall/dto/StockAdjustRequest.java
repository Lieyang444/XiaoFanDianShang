package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "库存调整请求")
public record StockAdjustRequest(
        @Schema(description = "库存变化量（非 0 整数，正数增加、负数减少；调整后库存不得为负）", example = "10")
        Integer delta,
        @Schema(description = "调整原因（去空白后 1-100 个字符）", example = "补货入库")
        String reason
) {
}
