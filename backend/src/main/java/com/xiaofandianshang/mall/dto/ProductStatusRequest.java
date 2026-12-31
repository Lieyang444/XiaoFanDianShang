package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "商品状态变更请求")
public record ProductStatusRequest(
        @Schema(description = "目标状态：draft / on / off", example = "off")
        String status
) {
}
