package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.dto.FunnelEventRequest;
import com.xiaofandianshang.mall.entity.FunnelEvent;
import com.xiaofandianshang.mall.repository.FunnelEventMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FunnelEventServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private FunnelEventMapper funnelEventMapper;
    private ProductMapper productMapper;
    private FunnelEventService service;

    @BeforeEach
    void setUp() {
        funnelEventMapper = mock(FunnelEventMapper.class);
        productMapper = mock(ProductMapper.class);
        service = new FunnelEventService(funnelEventMapper, productMapper, objectMapper, clock);
    }

    private FunnelEvent event(String eventId, String type) {
        return FunnelEvent.builder().id(1L).eventId(eventId).userId(1L).eventType(type)
                .productId(7L).payload("{\"page\":\"home\"}")
                .createdAt(LocalDateTime.of(2026, 12, 31, 13, 45, 0)).build();
    }

    @Test
    void reportValidatesEventIdTypeProductAndPayload() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.report(1L, new FunnelEventRequest("", "ORDER_CREATED", 0L, null)));
        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_REQUEST", ex.getCode());
        assertTrue(ex.getFieldErrors().containsKey("eventId"));
        assertTrue(ex.getFieldErrors().containsKey("eventType"));
        assertTrue(ex.getFieldErrors().containsKey("productId"));

        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.report(1L, new FunnelEventRequest("e-1", "PRODUCT_VIEW", 99L, null)));
        assertTrue(missing.getFieldErrors().get("productId").contains("不存在"));
        verify(funnelEventMapper, never()).insert(any());
    }

    @Test
    void reportPayloadOverLimitIsRejected() {
        when(productMapper.findById(7L)).thenReturn(mock(com.xiaofandianshang.mall.entity.Product.class));
        var payload = objectMapper.createObjectNode().put("k", "v".repeat(2200));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.report(1L, new FunnelEventRequest("e-1", "PRODUCT_VIEW", 7L, payload)));
        assertTrue(ex.getFieldErrors().containsKey("payload"));
        verify(funnelEventMapper, never()).insert(any());
    }

    @Test
    void reportInsertsNewEventWhenAbsent() {
        when(productMapper.findById(7L)).thenReturn(mock(com.xiaofandianshang.mall.entity.Product.class));
        when(funnelEventMapper.findByEventId("e-1")).thenReturn(null);
        when(funnelEventMapper.insert(any())).thenAnswer(invocation -> {
            FunnelEvent inserted = invocation.getArgument(0);
            inserted.setId(10L);
            return 1;
        });

        var result = service.report(1L, new FunnelEventRequest(" e-1 ", "PRODUCT_VIEW", 7L, null));

        assertTrue(result.created());
        assertEquals("e-1", result.event().eventId());
        assertEquals("PRODUCT_VIEW", result.event().eventType());
        assertEquals(LocalDateTime.of(2026, 12, 31, 13, 45, 0), result.event().createdAt());
        ArgumentCaptor<FunnelEvent> captor = ArgumentCaptor.forClass(FunnelEvent.class);
        verify(funnelEventMapper).insert(captor.capture());
        assertEquals(1L, captor.getValue().getUserId());
        assertEquals(7L, captor.getValue().getProductId());
    }

    @Test
    void reportReturnsExistingOnDuplicateEventIdAndRace() {
        when(productMapper.findById(7L)).thenReturn(mock(com.xiaofandianshang.mall.entity.Product.class));
        when(funnelEventMapper.findByEventId("e-1")).thenReturn(event("e-1", "PRODUCT_EXPOSURE"));

        var existing = service.report(1L, new FunnelEventRequest("e-1", "PRODUCT_EXPOSURE", 7L, null));
        assertFalse(existing.created());
        assertEquals(1L, existing.event().id());
        verify(funnelEventMapper, never()).insert(any());

        when(funnelEventMapper.findByEventId("e-2")).thenReturn(null, event("e-2", "PRODUCT_VIEW"));
        when(funnelEventMapper.insert(any())).thenThrow(new DuplicateKeyException("dup"));
        var raced = service.report(1L, new FunnelEventRequest("e-2", "PRODUCT_VIEW", 7L, null));
        assertFalse(raced.created());
        assertEquals("e-2", raced.event().eventId());
    }

    @Test
    void recordServerEventUsesDeterministicIdAndIgnoresDuplicates() {
        when(funnelEventMapper.findByEventId("PAY_SUCCESS:ORD1")).thenReturn(null);
        service.recordServerEvent("PAY_SUCCESS", 1L, "ORD1", 7L, LocalDateTime.of(2026, 12, 31, 14, 0));
        ArgumentCaptor<FunnelEvent> captor = ArgumentCaptor.forClass(FunnelEvent.class);
        verify(funnelEventMapper).insert(captor.capture());
        assertEquals("PAY_SUCCESS:ORD1", captor.getValue().getEventId());
        assertEquals("ORD1", captor.getValue().getOrderNo());
        assertEquals(7L, captor.getValue().getProductId());

        when(funnelEventMapper.findByEventId("ORDER_SHIPPED:ORD1")).thenReturn(event("ORDER_SHIPPED:ORD1", "ORDER_SHIPPED"));
        service.recordServerEvent("ORDER_SHIPPED", 1L, "ORD1", 7L, null);
        verify(funnelEventMapper, times(1)).insert(any());

        when(funnelEventMapper.findByEventId("REPURCHASE:ORD1")).thenReturn(null);
        when(funnelEventMapper.insert(any())).thenThrow(new DuplicateKeyException("dup"));
        service.recordServerEvent("REPURCHASE", 1L, "ORD1", 7L, null);
        service.recordServerEvent("PAY_SUCCESS", null, "ORD1", 7L, null);
    }

    @Test
    void queryAdminValidatesFiltersAndClampsSize() {
        when(funnelEventMapper.countAdmin(eq(1L), eq("ORD1"), eq("PAY_SUCCESS"))).thenReturn(1L);
        when(funnelEventMapper.findAdmin(eq(1L), eq("ORD1"), eq("PAY_SUCCESS"), anyInt(), anyInt()))
                .thenReturn(List.of(event("PAY_SUCCESS:ORD1", "PAY_SUCCESS")));

        var page = service.queryAdmin(1L, " ORD1 ", " PAY_SUCCESS ", 1, 100);
        assertEquals(1, page.items().size());
        assertEquals(50, page.size());
        verify(funnelEventMapper).findAdmin(1L, "ORD1", "PAY_SUCCESS", 0, 50);

        BusinessException invalid = assertThrows(BusinessException.class,
                () -> service.queryAdmin(0L, null, "UNKNOWN", 0, 0));
        assertTrue(invalid.getFieldErrors().containsKey("eventType"));
        assertTrue(invalid.getFieldErrors().containsKey("userId"));
        assertTrue(invalid.getFieldErrors().containsKey("page"));
        assertTrue(invalid.getFieldErrors().containsKey("size"));
        verify(funnelEventMapper, times(1)).findAdmin(any(), any(), any(), anyInt(), anyInt());
        verify(funnelEventMapper, times(1)).countAdmin(anyLong(), anyString(), anyString());
    }

    @Test
    void queryAdminReturnsEmptyPageWithoutQueryingRows() {
        when(funnelEventMapper.countAdmin(null, null, null)).thenReturn(0L);
        var page = service.queryAdmin(null, null, null, null, null);
        assertEquals(0, page.total());
        assertEquals(1, page.page());
        assertEquals(20, page.size());
        assertTrue(page.items().isEmpty());
        verify(funnelEventMapper, never()).findAdmin(any(), any(), any(), anyInt(), anyInt());
    }
}
