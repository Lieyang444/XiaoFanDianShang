package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "运营账号密码登录请求")
public record LoginRequest(
        @Schema(description = "运营账号用户名", example = "admin")
        String username,
        @Schema(description = "密码", example = "admin123")
        String password
) {
}
