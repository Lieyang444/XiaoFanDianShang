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
public class Payment {
    private Long id;
    private Long orderId;
    private String orderNo;
    private String transactionId;
    private Long amountCents;
    private String payChannel;
    private String status;
    private LocalDateTime paidAt;
    private String rawCallback;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
