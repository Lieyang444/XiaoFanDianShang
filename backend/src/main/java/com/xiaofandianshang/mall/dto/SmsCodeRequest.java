package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "发送买家登录验证码请求")
public record SmsCodeRequest(
        @Schema(description = "11 位中国大陆手机号", example = "13800000000")
        String phone
) {
}
