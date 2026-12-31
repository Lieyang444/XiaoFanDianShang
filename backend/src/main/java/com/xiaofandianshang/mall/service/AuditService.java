package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.entity.AuditLog;
import com.xiaofandianshang.mall.repository.AuditLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 审计日志写入：只追加。与调用方业务在同一事务内写入（依赖调用方事务）。
 */
@Service
@RequiredArgsConstructor
public class AuditService {

    public static final String ACTION_PRODUCT_PRICE_CHANGE = "PRODUCT_PRICE_CHANGE";
    public static final String ACTION_PRODUCT_STATUS_CHANGE = "PRODUCT_STATUS_CHANGE";
    public static final String ACTION_STOCK_ADJUST = "STOCK_ADJUST";
    public static final String ACTION_ORDER_SHIP = "ORDER_SHIP";
    public static final String ACTION_REFUND_APPROVE = "REFUND_APPROVE";
    public static final String ACTION_REFUND_REJECT = "REFUND_REJECT";

    public static final String TARGET_PRODUCT = "PRODUCT";
    public static final String TARGET_ORDER = "ORDER";
    public static final String TARGET_REFUND = "REFUND";

    private final AuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public void record(Long operatorId, String action, String targetType, Long targetId,
                       Object beforeValue, Object afterValue) {
        AuditLog log = AuditLog.builder()
                .operatorId(operatorId)
                .action(action)
                .targetType(targetType)
                .targetId(targetId)
                .beforeValue(toJson(beforeValue))
                .afterValue(toJson(afterValue))
                .createdAt(LocalDateTime.now(clock))
                .build();
        auditLogMapper.insert(log);
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("审计日志序列化失败", ex);
        }
    }
}
