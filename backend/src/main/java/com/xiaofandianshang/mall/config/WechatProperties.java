package com.xiaofandianshang.mall.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 微信小程序登录配置。dev 默认 mock=true；生产 mock=false 并使用真实 AppID/Secret。
 */
@Data
@ConfigurationProperties(prefix = "app.wechat")
public class WechatProperties {
    private boolean mock;
    private String appid;
    private String secret;
}
