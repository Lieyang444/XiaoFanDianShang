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
public class FunnelEvent {
    private Long id;
    private String eventId;
    private Long userId;
    private String eventType;
    private String orderNo;
    private Long productId;
    private String payload;
    private LocalDateTime createdAt;
}
