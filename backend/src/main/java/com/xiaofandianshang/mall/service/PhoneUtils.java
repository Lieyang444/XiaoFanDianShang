package com.xiaofandianshang.mall.service;

import java.util.regex.Pattern;

/**
 * 中国大陆手机号校验与脱敏工具：地址、用户资料、下单接口共用同一规则。
 * 明文手机号禁止进入日志，需要输出时必须使用 {@link #maskPhone(String)}。
 */
public final class PhoneUtils {

    public static final String PHONE_REGEX = "^1[3-9]\\d{9}$";
    private static final Pattern PHONE_PATTERN = Pattern.compile(PHONE_REGEX);

    private PhoneUtils() {
    }

    public static boolean isValid(String phone) {
        String normalized = normalize(phone);
        return normalized != null;
    }

    /**
     * 去首尾空白后返回合法手机号；非法返回 null。
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String stripped = raw.trim();
        if (!PHONE_PATTERN.matcher(stripped).matches()) {
            return null;
        }
        return stripped;
    }

    /**
     * 脱敏：11 位号码保留前 3 后 4（如 138****0000）；未绑定返回 null；其他形态整体掩码。
     */
    public static String maskPhone(String phone) {
        if (phone == null) {
            return null;
        }
        String stripped = phone.trim();
        if (stripped.isEmpty()) {
            return null;
        }
        if (PHONE_PATTERN.matcher(stripped).matches()) {
            return stripped.substring(0, 3) + "****" + stripped.substring(7);
        }
        return "****";
    }
}
