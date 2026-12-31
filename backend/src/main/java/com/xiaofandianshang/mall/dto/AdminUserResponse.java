package com.xiaofandianshang.mall.dto;

import java.time.LocalDateTime;

public record AdminUserResponse(
        Long id,
        String username,
        String nickname,
        String email,
        String role,
        String status,
        LocalDateTime createdAt
) {
}
