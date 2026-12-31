package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "申请退款请求（仅 PAID 或 SHIPPED 订单可申请）")
public record RefundRequest(
        @Schema(description = "退款原因", example = "不想要了")
        String reason,
        @Schema(description = "退款说明（选填）", example = "商品与描述不符")
        String description
) {
}
