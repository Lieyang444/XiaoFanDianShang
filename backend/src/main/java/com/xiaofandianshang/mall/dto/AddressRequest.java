package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "收货地址新增/更新请求")
public record AddressRequest(
        @Schema(description = "收货人姓名", example = "张三")
        String receiverName,
        @Schema(description = "收货人手机号（11 位中国大陆手机号）", example = "13800000000")
        String phone,
        @Schema(description = "省市区", example = "浙江省 杭州市 西湖区")
        String region,
        @Schema(description = "详细地址", example = "文三路 100 号")
        String detailAddress,
        @Schema(description = "是否设为默认地址", example = "true")
        Boolean isDefault
) {
}
