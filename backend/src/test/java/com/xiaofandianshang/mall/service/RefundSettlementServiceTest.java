package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ProductSnapshot;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Refund;
import com.xiaofandianshang.mall.entity.StockLog;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.PaymentMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RefundSettlementServiceTest {

    private RefundMapper refundMapper;
    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private ProductMapper productMapper;
    private ProductSnapshotProvider productSnapshotProvider;
    private StockLogMapper stockLogMapper;
    private PaymentMapper paymentMapper;
    private RefundSettlementService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));

    @BeforeEach
    void setUp() {
        refundMapper = mock(RefundMapper.class);
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        productMapper = mock(ProductMapper.class);
        productSnapshotProvider = mock(ProductSnapshotProvider.class);
        stockLogMapper = mock(StockLogMapper.class);
        paymentMapper = mock(PaymentMapper.class);
        service = new RefundSettlementService(refundMapper, orderMapper, orderItemMapper, productMapper,
                productSnapshotProvider, stockLogMapper, paymentMapper, clock);
    }

    private Refund refund(String status, String preStatus) {
        return Refund.builder().id(9L).refundNo("REF1").orderId(100L).orderNo("ORD1").userId(1L)
                .amountCents(15800L).status(status).preRefundOrderStatus(preStatus).build();
    }

    private OrderItem item() {
        return OrderItem.builder().id(501L).orderId(100L).productId(7L).unitPriceCents(7900L).qty(2)
                .subtotalCents(15800L).build();
    }

    @Test
    void paidRefundSuccessCompletesOrderPaymentAndRestoresStockOnce() {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("REFUNDING", "PAID"));
        when(refundMapper.markRefunded(eq("REF1"), eq("MOCK-REF1"), any())).thenReturn(1);
        when(orderMapper.markRefunded(eq("ORD1"), any())).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));
        when(productSnapshotProvider.lockSnapshot(7L))
                .thenReturn(new ProductSnapshot(7L, "机械键盘", 7900L, "on", 8, "img"));

        boolean result = service.markSuccess("REF1", "MOCK-REF1");

        assertTrue(result);
        verify(orderMapper).markRefunded(eq("ORD1"), any());
        verify(paymentMapper).updateStatusByOrderNo(eq("ORD1"), eq("REFUNDED"), any());
        verify(productMapper).increaseStock(eq(7L), eq(2), any());
        ArgumentCaptor<StockLog> logCaptor = ArgumentCaptor.forClass(StockLog.class);
        verify(stockLogMapper).insert(logCaptor.capture());
        assertEquals(8, logCaptor.getValue().getBeforeStock());
        assertEquals(10, logCaptor.getValue().getAfterStock());
        assertEquals(2, logCaptor.getValue().getDelta());
        assertNull(logCaptor.getValue().getOperatorId());
        assertEquals("REFUND_APPROVED:REF1", logCaptor.getValue().getReason());
    }

    @Test
    void shippedRefundSuccessDoesNotRestoreStock() {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("REFUNDING", "SHIPPED"));
        when(refundMapper.markRefunded(eq("REF1"), eq("MOCK-REF1"), any())).thenReturn(1);
        when(orderMapper.markRefunded(eq("ORD1"), any())).thenReturn(1);

        boolean result = service.markSuccess("REF1", "MOCK-REF1");

        assertTrue(result);
        verify(orderMapper).markRefunded(eq("ORD1"), any());
        verify(paymentMapper).updateStatusByOrderNo(eq("ORD1"), eq("REFUNDED"), any());
        verify(productMapper, never()).increaseStock(any(), eq(2), any());
        verify(stockLogMapper, never()).insert(any());
    }

    @Test
    void alreadyRefundedIsIdempotentAndDoesNotRestoreAgain() {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("REFUNDED", "PAID"));

        boolean result = service.markSuccess("REF1", "MOCK-REF1");

        assertTrue(result);
        verify(refundMapper, never()).markRefunded(anyString(), anyString(), any());
        verify(productMapper, never()).increaseStock(any(), eq(2), any());
        verify(stockLogMapper, never()).insert(any());
    }

    @Test
    void conditionUpdateZeroRowsWhenConcurrentlySettledIsIdempotent() {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("REFUNDING", "PAID"));
        when(refundMapper.markRefunded(eq("REF1"), any(), any())).thenReturn(0);
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("REFUNDED", "PAID"));

        boolean result = service.markSuccess("REF1", "MOCK-REF1");

        assertTrue(result);
        verify(orderMapper, never()).markRefunded(anyString(), any());
        verify(productMapper, never()).increaseStock(any(), eq(2), any());
    }

    @Test
    void nonRefundingStatusCannotSettle() {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("PENDING", "PAID"));
        assertFalse(service.markSuccess("REF1", "MOCK-REF1"));
        verify(orderMapper, never()).markRefunded(anyString(), any());
    }
}
