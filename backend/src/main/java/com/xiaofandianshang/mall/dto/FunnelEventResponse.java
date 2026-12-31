package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

public record FunnelEventResponse(
        Long id,
        String eventId,
        Long userId,
        String eventType,
        String orderNo,
        Long productId,
        JsonNode payload,
        LocalDateTime createdAt
) {
}
