package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "买家手机号验证码登录请求")
public record PhoneLoginRequest(
        @Schema(description = "11 位中国大陆手机号", example = "13800000000")
        String phone,
        @Schema(description = "6 位短信验证码", example = "123456")
        String code
) {
}
