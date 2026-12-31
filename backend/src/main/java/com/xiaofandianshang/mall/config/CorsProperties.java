package com.xiaofandianshang.mall.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@ConfigurationProperties(prefix = "app.cors")
public class CorsProperties {

    /**
     * 允许跨域访问的前端来源，多个来源用英文逗号分隔。
     */
    private List<String> allowedOrigins = new ArrayList<>(List.of("http://localhost:5173"));
}
