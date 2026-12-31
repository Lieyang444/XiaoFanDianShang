package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "客户端漏斗事件上报请求（仅 PRODUCT_EXPOSURE / PRODUCT_VIEW）")
public record FunnelEventRequest(
        @Schema(description = "事件幂等键（1-64 字符，建议 UUID）", example = "e-1")
        String eventId,
        @Schema(description = "事件类型：PRODUCT_EXPOSURE / PRODUCT_VIEW", example = "PRODUCT_VIEW")
        String eventType,
        @Schema(description = "商品 ID（必填正整数且商品存在）", example = "7")
        Long productId,
        @Schema(description = "非敏感上下文 JSON（选填，序列化后 ≤ 2048 字节）")
        JsonNode payload
) {
}
