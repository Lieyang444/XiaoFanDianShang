package com.xiaofandianshang.mall.service;

import org.springframework.http.HttpStatus;

import java.util.Map;

/**
 * 买家登录短信验证码服务：发送与一次性校验。
 */
public interface SmsCodeService {

    String INVALID_PHONE_MESSAGE = "请输入正确的 11 位手机号";
    String INVALID_CODE_MESSAGE = "验证码错误或已过期";

    /**
     * 向手机号发送登录验证码；mock 模式返回固定验证码，真实模式由实现发送后返回 null。
     */
    SmsCodeResult send(String rawPhone);

    /**
     * 校验并消费验证码；成功即失效，失败统一抛 400 INVALID_SMS_CODE。
     */
    void consume(String phone, String code);

    record SmsCodeResult(int expiresInSeconds, String mockCode) {
    }

    static BusinessException invalidPhone() {
        return BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                Map.of("phone", INVALID_PHONE_MESSAGE));
    }

    static BusinessException invalidCode() {
        return BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_SMS_CODE", INVALID_CODE_MESSAGE,
                Map.of("code", INVALID_CODE_MESSAGE));
    }
}
