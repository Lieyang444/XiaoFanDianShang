package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "创建订单请求（单笔订单仅含 1 个商品）")
public record OrderCreateRequest(
        @Schema(description = "买家收货地址 ID", example = "1")
        Long addressId,
        @Schema(description = "商品 ID（必须为在售且库存充足）", example = "1")
        Long productId,
        @Schema(description = "购买数量（1-99）", example = "1")
        Integer quantity,
        @Schema(description = "履约联系电话（11 位中国大陆手机号，下单后同步绑定至账号）", example = "13800000000")
        String contactPhone,
        @Schema(description = "买家备注（可选，最长 255 字符）", example = "尽快发货")
        String remark
) {
}
