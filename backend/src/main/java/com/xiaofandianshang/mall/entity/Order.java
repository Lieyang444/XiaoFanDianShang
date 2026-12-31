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
public class Order {
    private Long id;
    private String orderNo;
    private Long userId;
    /**
     * 订单总金额，单位分（= 商品单价分 × 数量）。
     */
    private Long totalAmountCents;
    private String status;
    private String receiverAddress;
    private String receiverName;
    private String receiverPhone;
    private String remark;
    private String paymentMethod;
    private LocalDateTime expiresAt;
    private String shippingCompany;
    private String shippingNo;
    private Integer abnormalFlag;
    private String abnormalReason;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime paidAt;
    private LocalDateTime shippedAt;
    private LocalDateTime completedAt;
    private LocalDateTime cancelledAt;
    private LocalDateTime refundedAt;

    /**
     * 联表查询附加字段：买家用户名
     */
    private String username;
    /**
     * 联表查询附加字段：买家昵称
     */
    private String nickname;
}
