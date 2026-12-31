package com.xiaofandianshang.mall.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class User {
    private Long id;
    private String username;
    /**
     * 密码慢哈希（数据库列 password_hash），禁止进入任何响应、错误或日志。
     */
    private String passwordHash;
    /**
     * 微信 openid（买家唯一标识）。
     */
    private String openid;
    private String nickname;
    private String email;
    /**
     * BUYER=买家 ADMIN=运营
     */
    private String role;
    /**
     * active / locked / deleted，见 UserStatus
     */
    private String status;
    private LocalDateTime createdAt;
}
