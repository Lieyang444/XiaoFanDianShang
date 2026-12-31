package com.xiaofandianshang.mall.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IdempotencyRecord {
    private Long id;
    private String actorType;
    private Long actorId;
    private String method;
    private String routeKey;
    private String idempotencyKey;
    private String requestHash;
    /**
     * 0 表示处理中；2xx 表示已完成可重放。
     */
    private Integer responseStatus;
    private String responseBody;
    private LocalDateTime createdAt;
    private LocalDateTime expiresAt;
}
