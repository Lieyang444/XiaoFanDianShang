package com.xiaofandianshang.mall.entity;

/**
 * 账号状态：active/locked/deleted 分别对应认证响应码 200/423/401。
 */
public final class UserStatus {

    public static final String ACTIVE = "active";
    public static final String LOCKED = "locked";
    public static final String DELETED = "deleted";

    private UserStatus() {
    }

    public static boolean isKnown(String status) {
        return ACTIVE.equals(status) || LOCKED.equals(status) || DELETED.equals(status);
    }
}
