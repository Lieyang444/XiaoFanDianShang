package com.xiaofandianshang.mall.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * 生产环境未接入真实短信通道时的占位实现：发送验证码返回 503 SMS_NOT_CONFIGURED，
 * 任何验证码校验均失败，避免以固定验证码在非 mock 环境登录。
 */
@Service
@ConditionalOnProperty(prefix = "app.sms", name = "mock", havingValue = "false", matchIfMissing = true)
public class UnconfiguredSmsCodeService implements SmsCodeService {

    @Override
    public SmsCodeResult send(String rawPhone) {
        String phone = PhoneUtils.normalize(rawPhone);
        if (phone == null) {
            throw SmsCodeService.invalidPhone();
        }
        throw BusinessException.of(HttpStatus.SERVICE_UNAVAILABLE, "SMS_NOT_CONFIGURED", "短信服务未配置，请联系平台管理员");
    }

    @Override
    public void consume(String phone, String code) {
        throw SmsCodeService.invalidCode();
    }
}
