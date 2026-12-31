package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "买家微信登录请求")
public record WechatLoginRequest(
        @Schema(description = "wx.login 返回的临时登录凭证 code", example = "mock-code-001")
        String code,
        @Schema(description = "昵称（选填，首次登录写入档案）", example = "微信用户")
        String nickname,
        @Schema(description = "头像 URL（选填）", example = "https://example.com/avatar.png")
        String avatarUrl
) {
}
