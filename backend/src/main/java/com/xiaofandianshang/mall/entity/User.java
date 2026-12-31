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
     * 头像地址（本站 /api/files/avatars/... 或外部 http(s) URL），可空。
     */
    private String avatarUrl;
    /**
     * 已绑定履约手机号（11 位大陆手机号明文，仅用于内部与脱敏输出，禁止进入日志）。
     */
    private String phone;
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
