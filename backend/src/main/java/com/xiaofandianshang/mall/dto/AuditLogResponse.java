package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

public record AuditLogResponse(
        Long id,
        Long operatorId,
        String operatorName,
        String action,
        String targetType,
        Long targetId,
        JsonNode beforeValue,
        JsonNode afterValue,
        LocalDateTime createdAt
) {
}
