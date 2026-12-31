package com.xiaofandianshang.mall.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "app.jwt")
public class JwtProperties {

    /**
     * HS256 签名密钥，长度至少 32 字节。
     */
    private String secret;

    /**
     * Token 有效期（毫秒），默认 24 小时。
     */
    private long expirationMs = 86400000L;
}
