package com.xiaofandianshang.mall.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 本地文件存储配置（头像等上传文件）。
 */
@Data
@ConfigurationProperties(prefix = "app.upload")
public class UploadProperties {
    private String dir = "uploads";
}
