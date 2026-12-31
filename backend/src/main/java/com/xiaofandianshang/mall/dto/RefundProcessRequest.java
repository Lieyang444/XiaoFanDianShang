package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "运营同意退款请求")
public record RefundProcessRequest(
        @Schema(description = "处理回复（选填）", example = "同意退款")
        String reply
) {
}
