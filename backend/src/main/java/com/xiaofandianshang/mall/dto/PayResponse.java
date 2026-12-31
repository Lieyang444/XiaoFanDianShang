package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "发起支付响应")
public record PayResponse(
        @Schema(description = "订单最新快照；dev mock 模式下已推进为 PAID，真实模式保持 PENDING_PAY 待回调")
        OrderResponse order,
        @Schema(description = "小程序调起微信收银台参数")
        PayParamsResponse payParams
) {
}
