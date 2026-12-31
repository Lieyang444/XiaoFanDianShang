package com.xiaofandianshang.mall.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 买家网页登录短信验证码配置。dev 默认 mock=true（固定验证码，不真发短信）；
 * 生产 mock=false 且未接入真实短信通道时发送接口返回 503 SMS_NOT_CONFIGURED。
 */
@Data
@ConfigurationProperties(prefix = "app.sms")
public class SmsProperties {
    private boolean mock;
    private String mockCode = "123456";
    private int codeTtlSeconds = 300;
    private int cooldownSeconds = 60;
}
