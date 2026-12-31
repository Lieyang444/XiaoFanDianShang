package com.xiaofandianshang.mall.dto;

/**
 * 资料更新请求：为 null 的字段表示「未提供，保持不变」；
 * avatarUrlProvided=true 且 avatarUrl=null 表示显式清除头像。
 */
public record UpdateProfileRequest(
        String nickname,
        String avatarUrl,
        String phone,
        boolean avatarUrlProvided
) {
    public UpdateProfileRequest(String nickname, String avatarUrl, String phone) {
        this(nickname, avatarUrl, phone, avatarUrl != null);
    }
}
