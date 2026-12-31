package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "支付订单请求")
public record PayRequest(
        @Schema(description = "支付方式（当前仅支持 WECHAT 模拟支付）", example = "WECHAT")
        String paymentMethod
) {
}
