package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.dto.AuditLogResponse;
import com.xiaofandianshang.mall.entity.AuditLog;
import com.xiaofandianshang.mall.repository.AuditLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuditLogQueryServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private AuditLogMapper auditLogMapper;
    private AuditService auditService;

    @BeforeEach
    void setUp() {
        auditLogMapper = mock(AuditLogMapper.class);
        auditService = new AuditService(auditLogMapper, objectMapper,
                Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai")));
    }

    private AuditLog log() {
        return AuditLog.builder().id(1L).operatorId(9L).operatorName("admin").action("ORDER_SHIP")
                .targetType("ORDER").targetId(10L).beforeValue("{\"status\":\"PAID\"}")
                .afterValue("{\"status\":\"SHIPPED\"}")
                .createdAt(LocalDateTime.of(2026, 12, 31, 13, 45)).build();
    }

    @Test
    void recordSerializesBeforeAfterAndStampsClock() {
        auditService.record(9L, AuditService.ACTION_ORDER_SHIP, AuditService.TARGET_ORDER, 10L,
                Map.of("status", "PAID"), Map.of("status", "SHIPPED"));

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogMapper).insert(captor.capture());
        AuditLog written = captor.getValue();
        assertEquals(9L, written.getOperatorId());
        assertEquals("ORDER_SHIP", written.getAction());
        assertEquals("ORDER", written.getTargetType());
        assertEquals(10L, written.getTargetId());
        assertEquals("{\"status\":\"PAID\"}", written.getBeforeValue());
        assertEquals("{\"status\":\"SHIPPED\"}", written.getAfterValue());
        assertEquals(LocalDateTime.of(2026, 12, 31, 13, 45), written.getCreatedAt());
    }

    @Test
    void recordAllowsNullValues() {
        auditService.record(null, AuditService.ACTION_STOCK_ADJUST, AuditService.TARGET_PRODUCT, 7L, null, null);
        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogMapper).insert(captor.capture());
        assertEquals(null, captor.getValue().getBeforeValue());
        assertEquals(null, captor.getValue().getAfterValue());
        assertEquals(null, captor.getValue().getOperatorId());
    }

    @Test
    void queryParsesFiltersAndMapsJsonPayloads() {
        AuditLogQueryService service = new AuditLogQueryService(auditLogMapper, objectMapper);
        when(auditLogMapper.countAdmin("ORDER_SHIP", "ORDER", 10L, 9L,
                LocalDateTime.of(2026, 12, 30, 0, 0), LocalDateTime.of(2026, 12, 31, 0, 0))).thenReturn(1L);
        when(auditLogMapper.findAdmin("ORDER_SHIP", "ORDER", 10L, 9L,
                LocalDateTime.of(2026, 12, 30, 0, 0), LocalDateTime.of(2026, 12, 31, 0, 0), 0, 20))
                .thenReturn(List.of(log()));

        var page = service.query(" ORDER_SHIP ", " ORDER ", 10L, 9L,
                "2026-12-30T00:00:00", "2026-12-31T00:00:00+08:00", 1, 20);

        assertEquals(1, page.items().size());
        AuditLogResponse item = page.items().get(0);
        assertEquals("admin", item.operatorName());
        assertEquals("PAID", item.beforeValue().path("status").asText());
        assertEquals("SHIPPED", item.afterValue().path("status").asText());
    }

    @Test
    void queryConvertsOffsetDateTimeToShanghaiLocal() {
        AuditLogQueryService service = new AuditLogQueryService(auditLogMapper, objectMapper);
        when(auditLogMapper.countAdmin(null, null, null, null,
                LocalDateTime.of(2026, 12, 30, 8, 0), LocalDateTime.of(2026, 12, 30, 9, 0))).thenReturn(0L);

        var page = service.query(null, null, null, null,
                "2026-12-30T00:00:00Z", "2026-12-30T01:00:00Z", null, null);
        assertEquals(0, page.total());
        assertEquals(20, page.size());
        verify(auditLogMapper, never()).findAdmin(any(), any(), any(), any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void queryRejectsInvalidFiltersAndPagination() {
        AuditLogQueryService service = new AuditLogQueryService(auditLogMapper, objectMapper);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.query("BAD_ACTION", "BAD_TYPE", 0L, -1L,
                        "not-a-time", "also-bad", 0, 0));

        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_REQUEST", ex.getCode());
        Map<String, String> errors = ex.getFieldErrors();
        for (String field : List.of("action", "targetType", "targetId", "operatorId", "from", "to", "page", "size")) {
            assertTrue(errors.containsKey(field), field);
        }

        BusinessException range = assertThrows(BusinessException.class,
                () -> service.query(null, null, null, null,
                        "2026-12-31T00:00:00", "2026-12-30T00:00:00", 1, 20));
        assertTrue(range.getFieldErrors().containsKey("from"));
        assertNotNull(range.getFieldErrors().get("from"));
    }

    @Test
    void queryClampsOversizedPageSize() {
        AuditLogQueryService service = new AuditLogQueryService(auditLogMapper, objectMapper);
        when(auditLogMapper.countAdmin(null, null, null, null, null, null)).thenReturn(0L);

        var page = service.query(null, null, null, null, null, null, 2, 100);
        assertEquals(50, page.size());
        assertEquals(2, page.page());
    }
}
