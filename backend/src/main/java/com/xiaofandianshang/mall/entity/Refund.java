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
     * PENDING / REFUNDING / REFUNDED / REJECTED / FAILED
     */
    private String status;
    private String reply;
    private String rejectReason;
    private Long operatorId;
    private LocalDateTime reviewedAt;
    private String wxRefundId;
    private String failReason;
    private String failCode;
    private Integer retryCount;
    private String preRefundOrderStatus;
    private LocalDateTime refundedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /**
     * 联表查询附加字段：买家用户名
     */
    private String username;
}
