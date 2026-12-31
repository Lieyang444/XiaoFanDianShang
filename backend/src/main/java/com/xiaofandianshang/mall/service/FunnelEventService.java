package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.dto.FunnelEventRequest;
import com.xiaofandianshang.mall.dto.FunnelEventResponse;
import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.entity.FunnelEvent;
import com.xiaofandianshang.mall.repository.FunnelEventMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 漏斗事件服务：客户端上报（幂等）+ 服务端同事务写入确定性事件 + 运营查询。
 */
@Service
@RequiredArgsConstructor
public class FunnelEventService {

    public static final String TYPE_PRODUCT_EXPOSURE = "PRODUCT_EXPOSURE";
    public static final String TYPE_PRODUCT_VIEW = "PRODUCT_VIEW";
    public static final String TYPE_ORDER_CREATED = "ORDER_CREATED";
    public static final String TYPE_PAY_SUCCESS = "PAY_SUCCESS";
    public static final String TYPE_ORDER_SHIPPED = "ORDER_SHIPPED";
    public static final String TYPE_REPURCHASE = "REPURCHASE";

    private static final Set<String> CLIENT_TYPES = Set.of(TYPE_PRODUCT_EXPOSURE, TYPE_PRODUCT_VIEW);
    private static final Set<String> ALL_TYPES = Set.of(
            TYPE_PRODUCT_EXPOSURE, TYPE_PRODUCT_VIEW, TYPE_ORDER_CREATED,
            TYPE_PAY_SUCCESS, TYPE_ORDER_SHIPPED, TYPE_REPURCHASE);
    private static final int EVENT_ID_MAX = 64;
    private static final int PAYLOAD_MAX_BYTES = 2048;
    private static final int MAX_PAGE_SIZE = 50;

    private final FunnelEventMapper funnelEventMapper;
    private final ProductMapper productMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public record ReportResult(boolean created, FunnelEventResponse event) {
    }

    public ReportResult report(Long userId, FunnelEventRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        String eventId = request == null || request.eventId() == null ? "" : request.eventId().strip();
        if (eventId.isEmpty() || eventId.length() > EVENT_ID_MAX) {
            errors.put("eventId", "eventId 长度需为 1-" + EVENT_ID_MAX + " 个字符");
        }
        String eventType = request == null ? null : request.eventType();
        if (eventType == null || !CLIENT_TYPES.contains(eventType)) {
            errors.put("eventType", "仅支持 PRODUCT_EXPOSURE / PRODUCT_VIEW");
        }
        Long productId = request == null ? null : request.productId();
        if (productId == null || productId <= 0) {
            errors.put("productId", "请选择商品");
        } else if (productMapper.findById(productId) == null) {
            errors.put("productId", "商品不存在");
        }
        String payloadJson = null;
        JsonNode payload = request == null ? null : request.payload();
        if (payload != null && !payload.isNull()) {
            try {
                payloadJson = objectMapper.writeValueAsString(payload);
            } catch (Exception ex) {
                errors.put("payload", "payload 格式不正确");
            }
            if (payloadJson != null && payloadJson.getBytes(StandardCharsets.UTF_8).length > PAYLOAD_MAX_BYTES) {
                errors.put("payload", "payload 不能超过 " + PAYLOAD_MAX_BYTES + " 字节");
            }
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        FunnelEvent existing = funnelEventMapper.findByEventId(eventId);
        if (existing != null) {
            return new ReportResult(false, toResponse(existing));
        }
        LocalDateTime now = LocalDateTime.now(clock);
        FunnelEvent event = FunnelEvent.builder()
                .eventId(eventId)
                .userId(userId)
                .eventType(eventType)
                .orderNo(null)
                .productId(productId)
                .payload(payloadJson)
                .createdAt(now)
                .build();
        try {
            funnelEventMapper.insert(event);
        } catch (DuplicateKeyException ex) {
            FunnelEvent duplicated = funnelEventMapper.findByEventId(eventId);
            if (duplicated != null) {
                return new ReportResult(false, toResponse(duplicated));
            }
            throw ex;
        }
        return new ReportResult(true, toResponse(event));
    }

    /**
     * 服务端同事务写入确定性事件：event_id = {eventType}:{orderNo}；重复写入忽略不阻断业务。
     */
    public void recordServerEvent(String eventType, Long userId, String orderNo, Long productId,
                                  LocalDateTime createdAt) {
        if (eventType == null || userId == null || orderNo == null || orderNo.isBlank()) {
            return;
        }
        String eventId = eventType + ":" + orderNo;
        if (funnelEventMapper.findByEventId(eventId) != null) {
            return;
        }
        try {
            funnelEventMapper.insert(FunnelEvent.builder()
                    .eventId(eventId)
                    .userId(userId)
                    .eventType(eventType)
                    .orderNo(orderNo)
                    .productId(productId)
                    .payload(null)
                    .createdAt(createdAt == null ? LocalDateTime.now(clock) : createdAt)
                    .build());
        } catch (DuplicateKeyException ex) {
            // 幂等：重复/并发写入视为已记录
        }
    }

    public PageResponse<FunnelEventResponse> queryAdmin(Long userId, String orderNo, String eventType,
                                                        Integer page, Integer size) {
        Map<String, String> errors = new LinkedHashMap<>();
        String normalizedOrderNo = orderNo == null || orderNo.isBlank() ? null : orderNo.strip();
        String normalizedEventType = null;
        if (eventType != null && !eventType.isBlank()) {
            normalizedEventType = eventType.strip();
            if (!ALL_TYPES.contains(normalizedEventType)) {
                errors.put("eventType", "事件类型参数不正确");
            }
        }
        if (userId != null && userId <= 0) {
            errors.put("userId", "userId 必须为正整数");
        }
        Paging.Params params = Paging.parse(page, size, 20, MAX_PAGE_SIZE, errors);
        if (!errors.isEmpty() || params == null) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        long total = funnelEventMapper.countAdmin(userId, normalizedOrderNo, normalizedEventType);
        List<FunnelEventResponse> items = total == 0
                ? List.of()
                : funnelEventMapper.findAdmin(userId, normalizedOrderNo, normalizedEventType,
                        params.offset(), params.size()).stream().map(this::toResponse).toList();
        return new PageResponse<>(items, total, params.page(), params.size());
    }

    private FunnelEventResponse toResponse(FunnelEvent event) {
        JsonNode payload = null;
        if (event.getPayload() != null && !event.getPayload().isBlank()) {
            try {
                payload = objectMapper.readTree(event.getPayload());
            } catch (Exception ex) {
                payload = null;
            }
        }
        return new FunnelEventResponse(
                event.getId(),
                event.getEventId(),
                event.getUserId(),
                event.getEventType(),
                event.getOrderNo(),
                event.getProductId(),
                payload,
                event.getCreatedAt());
    }
}
