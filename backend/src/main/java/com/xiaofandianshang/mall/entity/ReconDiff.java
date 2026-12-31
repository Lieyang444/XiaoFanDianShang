package com.xiaofandianshang.mall.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReconDiff {
    private Long id;
    private LocalDate bizDate;
    private String transactionId;
    private String orderNo;
    private String diffType;
    private Long localAmountCents;
    private Long wxAmountCents;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
