package com.xiaofandianshang.mall.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "app.order")
public class OrderProperties {

    /**
     * 订单待支付有效期（分钟），expiresAt = createdAt + expireMinutes。
     */
    private int expireMinutes = 30;

    /**
     * 超时关单扫描间隔（毫秒），固定延迟调度。
     */
    private long closeScanIntervalMs = 60000L;

    /**
     * 超时关单单次扫描最大处理订单数。
     */
    private int closeBatchSize = 100;
}
