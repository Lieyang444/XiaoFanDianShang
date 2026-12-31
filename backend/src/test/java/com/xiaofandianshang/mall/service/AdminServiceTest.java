package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.entity.UserStatus;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.ReconDiffMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import com.xiaofandianshang.mall.repository.UserMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminServiceTest {

    private final UserMapper userMapper = mock(UserMapper.class);
    private final ProductMapper productMapper = mock(ProductMapper.class);
    private final OrderMapper orderMapper = mock(OrderMapper.class);
    private final RefundMapper refundMapper = mock(RefundMapper.class);
    private final ReconDiffMapper reconDiffMapper = mock(ReconDiffMapper.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private final AdminService service = new AdminService(userMapper, productMapper,
            orderMapper, refundMapper, null, reconDiffMapper, clock);

    @Test
    void listUsersMasksPhoneAndKeepsAvatar() {
        User bound = User.builder().id(1L).username("wx_a").nickname("小明").role("BUYER")
                .status(UserStatus.ACTIVE).phone("13912345678").avatarUrl("/api/files/avatars/a.png").build();
        User unbound = User.builder().id(2L).username("wx_b").nickname("小红").role("BUYER")
                .status(UserStatus.ACTIVE).build();
        when(userMapper.findAll()).thenReturn(List.of(bound, unbound));

        var users = service.listUsers();

        assertEquals("139****5678", users.get(0).phone());
        assertEquals("/api/files/avatars/a.png", users.get(0).avatarUrl());
        assertNull(users.get(1).phone());
    }

    @Test
    void statsComputesTodayAndLast7DaysWindowsWithRatesAndAlerts() {
        when(userMapper.count()).thenReturn(5L);
        when(productMapper.countAll()).thenReturn(8L);
        when(orderMapper.count()).thenReturn(12L);
        when(refundMapper.countPending()).thenReturn(1L);
        when(orderMapper.sumSalesCents()).thenReturn(100000L);
        when(orderMapper.countAbnormal()).thenReturn(2L);
        when(reconDiffMapper.countOpen()).thenReturn(3L);
        when(refundMapper.countFailed()).thenReturn(1L);
        when(productMapper.countZeroStockOn()).thenReturn(4L);
        LocalDateTime todayStart = LocalDateTime.of(2026, 12, 31, 0, 0, 0);
        LocalDateTime last7Start = LocalDateTime.of(2026, 12, 25, 0, 0, 0);
        LocalDateTime now = LocalDateTime.of(2026, 12, 31, 13, 45, 0);
        when(orderMapper.countCreatedBetween(todayStart, now)).thenReturn(4L);
        when(orderMapper.countPaidBetween(todayStart, now)).thenReturn(3L);
        when(orderMapper.sumPaidGmvCentsBetween(todayStart, now)).thenReturn(30000L);
        when(refundMapper.countRefundedBetween(todayStart, now)).thenReturn(1L);
        when(orderMapper.countCreatedBetween(last7Start, now)).thenReturn(10L);
        when(orderMapper.countPaidBetween(last7Start, now)).thenReturn(6L);
        when(orderMapper.sumPaidGmvCentsBetween(last7Start, now)).thenReturn(168800L);
        when(refundMapper.countRefundedBetween(last7Start, now)).thenReturn(1L);

        var stats = service.stats();

        assertEquals(5L, stats.userCount());
        assertEquals(2L, stats.abnormalOrderCount());
        assertEquals(3L, stats.openReconDiffCount());
        assertEquals(1L, stats.failedRefundCount());
        assertEquals(4L, stats.zeroStockProductCount());
        assertEquals(todayStart, stats.today().startAt());
        assertEquals(now, stats.today().endAt());
        assertEquals(4L, stats.today().orderCount());
        assertEquals(3L, stats.today().paidOrderCount());
        assertEquals(30000L, stats.today().paidGmvCents());
        assertEquals("0.7500", stats.today().payConversionRate().toPlainString());
        assertEquals(1L, stats.today().refundedOrderCount());
        assertEquals("0.3333", stats.today().refundRate().toPlainString());
        assertEquals(last7Start, stats.last7Days().startAt());
        assertEquals(10L, stats.last7Days().orderCount());
        assertEquals(6L, stats.last7Days().paidOrderCount());
        assertEquals(168800L, stats.last7Days().paidGmvCents());
        assertEquals("0.6000", stats.last7Days().payConversionRate().toPlainString());
        assertEquals("0.1667", stats.last7Days().refundRate().toPlainString());
    }

    @Test
    void statsUsesZeroRatesWhenDenominatorIsZero() {
        LocalDateTime todayStart = LocalDateTime.of(2026, 12, 31, 0, 0, 0);
        LocalDateTime last7Start = LocalDateTime.of(2026, 12, 25, 0, 0, 0);
        LocalDateTime now = LocalDateTime.of(2026, 12, 31, 13, 45, 0);
        when(orderMapper.countCreatedBetween(todayStart, now)).thenReturn(0L);
        when(orderMapper.countPaidBetween(todayStart, now)).thenReturn(0L);
        when(orderMapper.sumPaidGmvCentsBetween(todayStart, now)).thenReturn(null);
        when(refundMapper.countRefundedBetween(todayStart, now)).thenReturn(0L);
        when(orderMapper.countCreatedBetween(last7Start, now)).thenReturn(0L);
        when(orderMapper.countPaidBetween(last7Start, now)).thenReturn(0L);
        when(orderMapper.sumPaidGmvCentsBetween(last7Start, now)).thenReturn(0L);
        when(refundMapper.countRefundedBetween(last7Start, now)).thenReturn(0L);

        var stats = service.stats();

        assertEquals("0.0000", stats.today().payConversionRate().toPlainString());
        assertEquals("0.0000", stats.today().refundRate().toPlainString());
        assertEquals(0L, stats.today().paidGmvCents());
        assertEquals("0.0000", stats.last7Days().payConversionRate().toPlainString());
    }
}
