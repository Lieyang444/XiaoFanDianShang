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
public class Refund {
    private Long id;
    private String refundNo;
    private Long orderId;
    private String orderNo;
    private Long userId;
    private Long amountCents;
    private String reason;
    private String description;
    /**
     * PENDING / APPROVED
     */
    private String status;
    private String reply;
    private LocalDateTime createdAt;
    private LocalDateTime processedAt;

    /**
     * 联表查询附加字段：买家用户名
     */
    private String username;
}
