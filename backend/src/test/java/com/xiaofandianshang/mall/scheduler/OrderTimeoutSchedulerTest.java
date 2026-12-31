package com.xiaofandianshang.mall.scheduler;

import com.xiaofandianshang.mall.config.OrderProperties;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.service.OrderTimeoutService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderTimeoutSchedulerTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private final LocalDateTime NOW = LocalDateTime.of(2026, 12, 31, 13, 45, 0);

    static class StubTimeoutService extends OrderTimeoutService {
        final List<String> attempted = new ArrayList<>();
        final List<String> closed = new ArrayList<>();
        RuntimeException errorForOrderNo;
        String errorOrderNo;

        StubTimeoutService() {
            super(null, null, null, null, null, Clock.systemDefaultZone());
        }

        @Override
        public boolean closeExpiredOrder(String orderNo, LocalDateTime now) {
            attempted.add(orderNo);
            if (errorOrderNo != null && errorOrderNo.equals(orderNo)) {
                throw new RuntimeException("boom");
            }
            closed.add(orderNo);
            return true;
        }
    }

    @Test
    void scansExpiredOrdersWithConfiguredBatchSizeAndIsolatesPerOrderErrors() {
        OrderMapper orderMapper = mock(OrderMapper.class);
        StubTimeoutService timeoutService = new StubTimeoutService();
        timeoutService.errorOrderNo = "ORD1";
        OrderProperties properties = new OrderProperties();
        properties.setCloseBatchSize(50);
        Order first = Order.builder().id(1L).orderNo("ORD1").build();
        Order second = Order.builder().id(2L).orderNo("ORD2").build();
        when(orderMapper.findExpiredPending(NOW, 50)).thenReturn(List.of(first, second));
        OrderTimeoutScheduler scheduler = new OrderTimeoutScheduler(orderMapper, timeoutService, properties, clock);

        scheduler.closeExpiredOrders();

        assertEquals(List.of("ORD1", "ORD2"), timeoutService.attempted);
        assertEquals(List.of("ORD2"), timeoutService.closed);
    }

    @Test
    void noExpiredOrdersSkipsServiceCalls() {
        OrderMapper orderMapper = mock(OrderMapper.class);
        StubTimeoutService timeoutService = new StubTimeoutService();
        when(orderMapper.findExpiredPending(NOW, 100)).thenReturn(List.of());
        OrderTimeoutScheduler scheduler = new OrderTimeoutScheduler(orderMapper, timeoutService,
                new OrderProperties(), clock);

        scheduler.closeExpiredOrders();

        assertEquals(List.of(), timeoutService.attempted);
    }

    @Test
    void scanFailureIsLoggedWithoutThrowing() {
        OrderMapper orderMapper = mock(OrderMapper.class);
        StubTimeoutService timeoutService = new StubTimeoutService();
        when(orderMapper.findExpiredPending(NOW, 100)).thenThrow(new RuntimeException("db down"));
        OrderTimeoutScheduler scheduler = new OrderTimeoutScheduler(orderMapper, timeoutService,
                new OrderProperties(), clock);

        scheduler.closeExpiredOrders();

        assertEquals(List.of(), timeoutService.attempted);
    }
}
