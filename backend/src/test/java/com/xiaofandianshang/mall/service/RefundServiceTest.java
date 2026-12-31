package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.RefundProcessRequest;
import com.xiaofandianshang.mall.dto.RefundRequest;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Refund;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RefundServiceTest {

    private RefundMapper refundMapper;
    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private ProductMapper productMapper;
    private RefundService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));

    @BeforeEach
    void setUp() {
        refundMapper = mock(RefundMapper.class);
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        productMapper = mock(ProductMapper.class);
        service = new RefundService(refundMapper, orderMapper, orderItemMapper, productMapper, clock);
    }

    private Order order(String status) {
        return Order.builder().id(100L).orderNo("ORD1").userId(1L).totalAmountCents(15800L).status(status).build();
    }

    @Test
    void refundOnlyAllowedFromPaidOrShipped() {
        for (String status : List.of("PENDING_PAY", "COMPLETED", "CANCELLED", "REFUNDING", "REFUNDED")) {
            when(orderMapper.findByOrderNoAndUser("ORD1", 1L)).thenReturn(order(status));
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.apply(1L, "ORD1", new RefundRequest("不想买了", "")));
            assertEquals(409, ex.getStatus().value(), status);
            assertEquals("INVALID_STATE_TRANSITION", ex.getCode(), status);
        }
        verify(refundMapper, never()).insert(any());
    }

    @Test
    void applyFromPaidOrShippedCreatesRefundAndMovesOrderToRefunding() {
        for (String status : List.of("PAID", "SHIPPED")) {
            Order current = order(status);
            when(orderMapper.findByOrderNoAndUser("ORD1", 1L)).thenReturn(current);
            when(refundMapper.findByOrderId(100L)).thenReturn(null);
            when(orderMapper.markRefunding("ORD1", 1L)).thenReturn(1);
            AtomicReference<Refund> saved = new AtomicReference<>();
            when(refundMapper.insert(any(Refund.class))).thenAnswer(inv -> {
                Refund r = inv.getArgument(0);
                r.setId(9L);
                saved.set(r);
                return 1;
            });
            when(refundMapper.findByRefundNo(anyString())).thenAnswer(inv -> saved.get());

            var response = service.apply(1L, "ORD1", new RefundRequest("商品不合适", "描述"));

            assertEquals("PENDING", response.status());
        }
        verify(orderMapper, org.mockito.Mockito.times(2)).markRefunding("ORD1", 1L);
        ArgumentCaptor<Refund> captor = ArgumentCaptor.forClass(Refund.class);
        verify(refundMapper, org.mockito.Mockito.times(2)).insert(captor.capture());
        for (Refund value : captor.getAllValues()) {
            assertEquals(15800L, value.getAmountCents());
            assertEquals("PENDING", value.getStatus());
            assertTrue(value.getRefundNo().startsWith("REF"));
        }
    }

    @Test
    void approveRefundCompletesOrderAndRestoresStock() {
        Refund refund = Refund.builder().id(9L).refundNo("REF1").orderId(100L).orderNo("ORD1")
                .userId(1L).amountCents(15800L).status("PENDING").build();
        Refund approved = Refund.builder().id(9L).refundNo("REF1").orderId(100L).orderNo("ORD1")
                .userId(1L).amountCents(15800L).status("APPROVED").reply("退款已原路退回").build();
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund, approved);
        when(refundMapper.markApproved(eq("REF1"), anyString(), any())).thenReturn(1);
        when(orderMapper.markRefunded(eq("ORD1"), any())).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(
                OrderItem.builder().id(501L).orderId(100L).productId(7L).priceCents(7900L).quantity(2).build()));

        var response = service.approve("REF1", new RefundProcessRequest("退款已原路退回"));

        assertEquals("APPROVED", response.status());
        verify(productMapper).increaseStock(7L, 2);
        verify(orderMapper).markRefunded(eq("ORD1"), any());

        when(refundMapper.findByRefundNo("REF2")).thenReturn(Refund.builder().id(10L).refundNo("REF2").status("APPROVED").build());
        BusinessException conflict = assertThrows(BusinessException.class,
                () -> service.approve("REF2", null));
        assertEquals(409, conflict.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", conflict.getCode());
        verify(orderMapper, never()).markRefunded(eq("REF2"), any());
    }
}
