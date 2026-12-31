package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ConfirmPaymentCommand;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Payment;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.PaymentMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentConfirmationServiceTest {

    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private ProductMapper productMapper;
    private PaymentMapper paymentMapper;
    private FunnelEventService funnelEventService;
    private AlertService alertService;
    private PaymentConfirmationService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private final LocalDateTime NOW = LocalDateTime.of(2026, 12, 31, 13, 45, 0);

    @BeforeEach
    void setUp() {
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        productMapper = mock(ProductMapper.class);
        paymentMapper = mock(PaymentMapper.class);
        funnelEventService = mock(FunnelEventService.class);
        alertService = mock(AlertService.class);
        service = new PaymentConfirmationService(orderMapper, orderItemMapper, productMapper, paymentMapper, clock,
                funnelEventService, alertService);
    }

    private Order order(String status) {
        return Order.builder().id(100L).orderNo("ORD1").userId(1L).totalAmountCents(15800L)
                .status(status).createdAt(NOW).updatedAt(NOW).build();
    }

    private OrderItem item() {
        return OrderItem.builder().id(501L).orderId(100L).productId(7L).productTitle("机械键盘")
                .unitPriceCents(7900L).qty(2).subtotalCents(15800L).build();
    }

    private ConfirmPaymentCommand command() {
        return new ConfirmPaymentCommand("ORD1", "WX-TXN-1", 15800L, NOW.minusSeconds(5),
                "{\"id\":\"notify-1\"}");
    }

    @Test
    void confirmWritesPaymentAdvancesOrderAndIncreasesSalesOnce() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("PENDING_PAY"));
        when(orderMapper.markPaidByPayment("ORD1", "WECHAT", NOW.minusSeconds(5), NOW)).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));

        service.confirm(command());

        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentMapper).insert(captor.capture());
        Payment payment = captor.getValue();
        assertEquals(100L, payment.getOrderId());
        assertEquals("ORD1", payment.getOrderNo());
        assertEquals("WX-TXN-1", payment.getTransactionId());
        assertEquals(15800L, payment.getAmountCents());
        assertEquals("WECHAT", payment.getPayChannel());
        assertEquals("SUCCESS", payment.getStatus());
        assertEquals(NOW.minusSeconds(5), payment.getPaidAt());
        assertEquals("{\"id\":\"notify-1\"}", payment.getRawCallback());
        verify(productMapper).increaseSales(7L, 2);
        verify(orderMapper, never()).markAbnormal(anyString(), anyString(), any());
        verify(funnelEventService).recordServerEvent(eq("PAY_SUCCESS"), eq(1L), eq("ORD1"), eq(7L), eq(NOW));
        verify(funnelEventService, never()).recordServerEvent(eq("REPURCHASE"), any(), any(), any(), any());
    }

    @Test
    void secondPaidOrderRecordsRepurchaseEventInSameTransaction() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("PENDING_PAY"));
        when(orderMapper.countOtherPaidOrders(1L, 100L)).thenReturn(1L);
        when(orderMapper.markPaidByPayment("ORD1", "WECHAT", NOW.minusSeconds(5), NOW)).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));

        service.confirm(command());

        verify(funnelEventService).recordServerEvent(eq("PAY_SUCCESS"), eq(1L), eq("ORD1"), eq(7L), eq(NOW));
        verify(funnelEventService).recordServerEvent(eq("REPURCHASE"), eq(1L), eq("ORD1"), eq(7L), eq(NOW));
    }

    @Test
    void latePaymentAfterCancelSelectsAlertService() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("CANCELLED"));

        service.confirm(command());

        verify(alertService).paymentAbnormal(eq("PAID_AFTER_CANCELLED"), eq("ORD1"), eq("WX-TXN-1"), eq(15800L));
        verify(funnelEventService, never()).recordServerEvent(any(), any(), any(), any(), any());
    }

    @Test
    void duplicateTransactionIdIsIdempotent() {
        Payment existing = Payment.builder().id(9L).orderId(100L).orderNo("ORD1").transactionId("WX-TXN-1")
                .amountCents(15800L).payChannel("WECHAT").status("SUCCESS").paidAt(NOW).build();
        when(paymentMapper.findByTransactionId("WX-TXN-1")).thenReturn(existing);

        service.confirm(command());

        verify(paymentMapper, never()).insert(any());
        verify(orderMapper, never()).markPaidByPayment(anyString(), anyString(), any(), any());
        verify(productMapper, never()).increaseSales(anyLong(), anyInt());
        verify(orderMapper, never()).markAbnormal(anyString(), anyString(), any());
    }

    @Test
    void latePaymentAfterCancelKeepsCancelledAndMarksAbnormal() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("CANCELLED"));

        service.confirm(command());

        verify(paymentMapper).insert(any(Payment.class));
        verify(orderMapper).markAbnormal(eq("ORD1"), eq("PAID_AFTER_CANCELLED"), eq(NOW));
        verify(orderMapper, never()).markPaidByPayment(anyString(), anyString(), any(), any());
        verify(productMapper, never()).increaseSales(anyLong(), anyInt());
    }

    @Test
    void raceWhereConditionalUpdateAffectsZeroAndOrderBecomesCancelledMarksAbnormal() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("PENDING_PAY"), order("CANCELLED"));
        when(orderMapper.markPaidByPayment("ORD1", "WECHAT", NOW.minusSeconds(5), NOW)).thenReturn(0);

        service.confirm(command());

        verify(orderMapper).markAbnormal("ORD1", "PAID_AFTER_CANCELLED", NOW);
        verify(productMapper, never()).increaseSales(anyLong(), anyInt());
    }

    @Test
    void paymentMismatchRecordsExceptionPaymentAndMarksOrderAbnormal() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("PENDING_PAY"));

        service.recordAnomaly("ORD1", "WX-TXN-9", 100L, "{\"raw\":true}", "PAYMENT_MISMATCH");

        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentMapper).insert(captor.capture());
        assertEquals("EXCEPTION", captor.getValue().getStatus());
        assertEquals(100L, captor.getValue().getAmountCents());
        assertEquals("WX-TXN-9", captor.getValue().getTransactionId());
        verify(orderMapper).markAbnormal("ORD1", "PAYMENT_MISMATCH", NOW);
        verify(orderMapper, never()).markPaidByPayment(anyString(), anyString(), any(), any());
        verify(productMapper, never()).increaseSales(anyLong(), anyInt());
    }

    @Test
    void oversizedRawCallbackIsReplacedWithValidJsonSummary() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("PENDING_PAY"));
        when(orderMapper.markPaidByPayment("ORD1", "WECHAT", NOW, NOW)).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));
        String huge = "x".repeat(70 * 1024);

        service.confirm(new ConfirmPaymentCommand("ORD1", "WX-TXN-2", 15800L, NOW, huge));

        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentMapper).insert(captor.capture());
        String stored = captor.getValue().getRawCallback();
        assertTrue(stored.startsWith("{\"truncated\":true,\"originalLength\":"));
        assertEquals("{\"truncated\":true,\"originalLength\":" + huge.length() + "}", stored);
    }
}
