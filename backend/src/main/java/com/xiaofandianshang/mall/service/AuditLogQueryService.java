package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.dto.AuditLogResponse;
import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.entity.AuditLog;
import com.xiaofandianshang.mall.repository.AuditLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 审计日志只读查询（无修改/删除方法）。
 */
@Service
@RequiredArgsConstructor
public class AuditLogQueryService {

    private static final Set<String> ACTIONS = Set.of(
            AuditService.ACTION_PRODUCT_PRICE_CHANGE,
            AuditService.ACTION_PRODUCT_STATUS_CHANGE,
            AuditService.ACTION_STOCK_ADJUST,
            AuditService.ACTION_ORDER_SHIP,
            AuditService.ACTION_REFUND_APPROVE,
            AuditService.ACTION_REFUND_REJECT);
    private static final Set<String> TARGET_TYPES = Set.of(
            AuditService.TARGET_PRODUCT, AuditService.TARGET_ORDER, AuditService.TARGET_REFUND);
    private static final int MAX_PAGE_SIZE = 50;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final AuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    public PageResponse<AuditLogResponse> query(String action, String targetType, Long targetId, Long operatorId,
                                                String from, String to, Integer page, Integer size) {
        Map<String, String> errors = new LinkedHashMap<>();
        String normalizedAction = blankToNull(action);
        if (normalizedAction != null && !ACTIONS.contains(normalizedAction)) {
            errors.put("action", "审计动作参数不正确");
        }
        String normalizedTargetType = blankToNull(targetType);
        if (normalizedTargetType != null && !TARGET_TYPES.contains(normalizedTargetType)) {
            errors.put("targetType", "对象类型参数不正确");
        }
        if (targetId != null && targetId <= 0) {
            errors.put("targetId", "targetId 必须为正整数");
        }
        if (operatorId != null && operatorId <= 0) {
            errors.put("operatorId", "operatorId 必须为正整数");
        }
        LocalDateTime fromTime = parseTime(from, "from", errors);
        LocalDateTime toTime = parseTime(to, "to", errors);
        if (fromTime != null && toTime != null && fromTime.isAfter(toTime)) {
            errors.putIfAbsent("from", "开始时间不能晚于结束时间");
        }
        Paging.Params params = Paging.parse(page, size, 20, MAX_PAGE_SIZE, errors);
        if (!errors.isEmpty() || params == null) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        long total = auditLogMapper.countAdmin(normalizedAction, normalizedTargetType, targetId, operatorId,
                fromTime, toTime);
        List<AuditLogResponse> items = total == 0
                ? List.of()
                : auditLogMapper.findAdmin(normalizedAction, normalizedTargetType, targetId, operatorId,
                        fromTime, toTime, params.offset(), params.size()).stream().map(this::toResponse).toList();
        return new PageResponse<>(items, total, params.page(), params.size());
    }

    private LocalDateTime parseTime(String raw, String field, Map<String, String> errors) {
        String value = blankToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException ignored) {
            // 尝试带偏移量的 ISO 时间
        }
        try {
            return OffsetDateTime.parse(value).atZoneSameInstant(ZONE).toLocalDateTime();
        } catch (DateTimeParseException ex) {
            errors.put(field, "时间格式不正确，需为 ISO 8601 日期时间");
            return null;
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private AuditLogResponse toResponse(AuditLog log) {
        return new AuditLogResponse(
                log.getId(),
                log.getOperatorId(),
                log.getOperatorName(),
                log.getAction(),
                log.getTargetType(),
                log.getTargetId(),
                readJson(log.getBeforeValue()),
                readJson(log.getAfterValue()),
                log.getCreatedAt());
    }

    private JsonNode readJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            return null;
        }
    }
}
