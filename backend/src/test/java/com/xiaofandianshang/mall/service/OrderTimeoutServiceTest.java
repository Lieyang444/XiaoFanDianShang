package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ProductSnapshot;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.StockLog;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.StockLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderTimeoutServiceTest {

    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private ProductSnapshotProvider productSnapshotProvider;
    private ProductMapper productMapper;
    private StockLogMapper stockLogMapper;
    private OrderTimeoutService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private final LocalDateTime NOW = LocalDateTime.of(2026, 12, 31, 13, 45, 0);

    @BeforeEach
    void setUp() {
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        productSnapshotProvider = mock(ProductSnapshotProvider.class);
        productMapper = mock(ProductMapper.class);
        stockLogMapper = mock(StockLogMapper.class);
        service = new OrderTimeoutService(orderMapper, orderItemMapper, productSnapshotProvider,
                productMapper, stockLogMapper, clock);
    }

    @Test
    void closesExpiredOrderRestoresStockAndWritesTimeoutLog() {
        Order order = Order.builder().id(100L).orderNo("ORD1").status("PENDING_PAY").build();
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order);
        when(orderMapper.markCancelledByTimeout("ORD1", NOW)).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(
                OrderItem.builder().id(501L).orderId(100L).productId(7L).qty(2).unitPriceCents(7900L)
                        .subtotalCents(15800L).build()));
        when(productSnapshotProvider.lockSnapshot(7L))
                .thenReturn(new ProductSnapshot(7L, "机械键盘", 7900L, "on", 8, "img"));

        boolean closed = service.closeExpiredOrder("ORD1", NOW);

        assertTrue(closed);
        verify(productMapper).increaseStock(7L, 2, NOW);
        ArgumentCaptor<StockLog> captor = ArgumentCaptor.forClass(StockLog.class);
        verify(stockLogMapper).insert(captor.capture());
        assertEquals(8, captor.getValue().getBeforeStock());
        assertEquals(10, captor.getValue().getAfterStock());
        assertEquals(2, captor.getValue().getDelta());
        assertNull(captor.getValue().getOperatorId());
        assertEquals("ORDER_TIMEOUT:ORD1", captor.getValue().getReason());
        assertEquals(NOW, captor.getValue().getCreatedAt());
    }

    @Test
    void alreadyHandledOrderIsSkippedIdempotently() {
        Order order = Order.builder().id(100L).orderNo("ORD1").status("PAID").build();
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order);
        when(orderMapper.markCancelledByTimeout("ORD1", NOW)).thenReturn(0);

        boolean closed = service.closeExpiredOrder("ORD1", NOW);

        assertFalse(closed);
        verify(productMapper, never()).increaseStock(anyLong(), anyInt(), any());
        verify(stockLogMapper, never()).insert(any());
    }

    @Test
    void missingOrderIsSkipped() {
        when(orderMapper.findByOrderNo("ORD-X")).thenReturn(null);

        assertFalse(service.closeExpiredOrder("ORD-X", NOW));
        verify(orderItemMapper, never()).findByOrderId(any());
        verify(productMapper, never()).increaseStock(anyLong(), anyInt(), any());
    }
}
