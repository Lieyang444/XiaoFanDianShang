package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "发送买家登录验证码响应")
public record SmsCodeResponse(
        @Schema(description = "验证码有效期（秒）", example = "300")
        int expiresInSeconds,
        @Schema(description = "dev/mock 模式返回的固定验证码；真实短信模式为 null", example = "123456", nullable = true)
        String mockCode
) {
}
