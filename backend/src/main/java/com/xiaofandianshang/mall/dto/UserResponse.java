package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

/**
 * 用户资源响应白名单；禁止包含 password_hash、password、salt、verification_code 等敏感字段。
 * phone 为脱敏值（maskPhone）或 null。
 */
public record UserResponse(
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
