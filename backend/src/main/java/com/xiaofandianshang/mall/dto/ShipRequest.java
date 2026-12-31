package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "运营发货请求")
public record ShipRequest(
        @Schema(description = "物流公司（必填，去空白后 1-64 字符）", example = "顺丰速运")
        String shippingCompany,
        @Schema(description = "物流单号（必填，去空白后 1-64 字符）", example = "SF1234567890")
        String shippingNo
) {
}
