package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

/**
 * 运营视角用户响应：phone 一律为脱敏值（maskPhone）或 null。
 */
public record AdminUserResponse(
        Long id,
        String username,
        String nickname,
        String email,
        String role,
        String status,
        LocalDateTime createdAt,
        String avatarUrl,
        String phone
) {
}
