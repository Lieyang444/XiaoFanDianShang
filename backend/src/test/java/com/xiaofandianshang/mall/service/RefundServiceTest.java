package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.dto.RefundProcessRequest;
import com.xiaofandianshang.mall.dto.RefundRejectRequest;
import com.xiaofandianshang.mall.dto.RefundRequest;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.Refund;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
    private WxPayProperties payProperties;
    private MockRefundGateway mockRefundGateway;
    private WechatRefundGateway wechatRefundGateway;
    private RefundStateService refundStateService;
    private RefundSettlementService refundSettlementService;
    private RefundService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));

    @BeforeEach
    void setUp() {
        refundMapper = mock(RefundMapper.class);
        orderMapper = mock(OrderMapper.class);
        payProperties = new WxPayProperties();
        payProperties.setMock(true);
        mockRefundGateway = mock(MockRefundGateway.class);
        wechatRefundGateway = mock(WechatRefundGateway.class);
        refundStateService = mock(RefundStateService.class);
        refundSettlementService = mock(RefundSettlementService.class);
        service = new RefundService(refundMapper, orderMapper, payProperties, mockRefundGateway,
                wechatRefundGateway, refundStateService, refundSettlementService, clock);
    }

    private Order order(String orderNo, String status) {
        return Order.builder().id(100L).orderNo(orderNo).userId(1L).totalAmountCents(15800L)
                .status(status).build();
    }

    private Refund refund(String refundNo, String status) {
        return Refund.builder().id(9L).refundNo(refundNo).orderId(100L).orderNo("ORD1").userId(1L)
                .amountCents(15800L).reason("商品不合适").description("").status(status)
                .preRefundOrderStatus("PAID").retryCount(0)
                .createdAt(LocalDateTime.of(2026, 12, 31, 13, 0)).build();
    }

    @Test
    void applyRejectsMissingOrderOthersOrderAndInvalidStatus() {
        when(orderMapper.findByOrderNo("ORD-X")).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.apply(1L, "ORD-X", new RefundRequest("不想买了", "")));
        assertEquals(404, missing.getStatus().value());

        Order other = Order.builder().id(100L).orderNo("ORD1").userId(2L).totalAmountCents(15800L)
                .status("PAID").build();
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(other);
        BusinessException forbidden = assertThrows(BusinessException.class,
                () -> service.apply(1L, "ORD1", new RefundRequest("不想买了", "")));
        assertEquals(403, forbidden.getStatus().value());
        assertEquals("FORBIDDEN", forbidden.getCode());

        for (String status : List.of("PENDING_PAY", "REFUNDING", "COMPLETED", "CANCELLED", "REFUNDED")) {
            when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("ORD1", status));
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.apply(1L, "ORD1", new RefundRequest("不想买了", "")));
            assertEquals(409, ex.getStatus().value(), status);
            assertEquals("INVALID_STATE_TRANSITION", ex.getCode(), status);
        }
        verify(refundMapper, never()).insert(any());
    }

    @Test
    void applyRejectsInvalidFieldsAndActiveRefund() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("ORD1", "PAID"));
        BusinessException reason = assertThrows(BusinessException.class,
                () -> service.apply(1L, "ORD1", new RefundRequest("  ", "x")));
        assertEquals(400, reason.getStatus().value());
        assertTrue(reason.getFieldErrors().containsKey("reason"));

        when(refundMapper.findActiveByOrderId(100L)).thenReturn(refund("REF0", "PENDING"));
        BusinessException active = assertThrows(BusinessException.class,
                () -> service.apply(1L, "ORD1", new RefundRequest("商品不合适", "")));
        assertEquals(409, active.getStatus().value());
        assertEquals("该订单已有处理中的退款申请", active.getMessage());
    }

    @Test
    void applyFromPaidOrShippedRecordsPreStatusAndMovesOrderToRefunding() {
        for (String status : List.of("PAID", "SHIPPED")) {
            when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("ORD1", status));
            when(refundMapper.findActiveByOrderId(100L)).thenReturn(null);
            when(orderMapper.markRefunding("ORD1", 1L)).thenReturn(1);
            AtomicReference<Refund> saved = new AtomicReference<>();
            when(refundMapper.insert(any(Refund.class))).thenAnswer(inv -> {
                Refund r = inv.getArgument(0);
                r.setId(9L);
                saved.set(r);
                return 1;
            });
            when(refundMapper.findByRefundNo(anyString())).thenAnswer(inv -> saved.get());

            var response = service.apply(1L, "ORD1", new RefundRequest(" 商品不合适 ", " 描述 "));

            assertEquals("PENDING", response.status());
            assertEquals(status, response.preRefundOrderStatus());
        }
        ArgumentCaptor<Refund> captor = ArgumentCaptor.forClass(Refund.class);
        verify(refundMapper, org.mockito.Mockito.times(2)).insert(captor.capture());
        for (Refund value : captor.getAllValues()) {
            assertEquals(15800L, value.getAmountCents());
            assertEquals("PENDING", value.getStatus());
            assertTrue(value.getRefundNo().startsWith("REF"));
            assertEquals("商品不合适", value.getReason());
        }
        verify(orderMapper, org.mockito.Mockito.times(2)).markRefunding("ORD1", 1L);
    }

    @Test
    void approveCallsGatewayAndSettlesOnSuccess() {
        Refund reviewed = refund("REF1", "REFUNDING");
        Refund refunded = refund("REF1", "REFUNDED");
        refunded.setRefundedAt(LocalDateTime.of(2026, 12, 31, 13, 45));
        refunded.setWxRefundId("MOCK-REF1");
        when(refundStateService.beginReview("REF1", 9L, "同意")).thenReturn(reviewed);
        when(mockRefundGateway.refund(any())).thenReturn(RefundGateway.RefundResult.success("MOCK-REF1"));
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refunded);

        var response = service.approve("REF1", 9L, new RefundProcessRequest("同意"));

        assertEquals("REFUNDED", response.status());
        assertEquals("MOCK-REF1", response.wxRefundId());
        assertNotNull(response.refundedAt());
        verify(refundSettlementService).markSuccess("REF1", "MOCK-REF1");
        verify(refundStateService, never()).markFailed(anyString(), anyString(), anyString(), any());
    }

    @Test
    void approveGatewayFailureKeepsRefundingAndRecordsFailureInsteadOf5xx() {
        Refund reviewed = refund("REF1", "REFUNDING");
        Refund failed = refund("REF1", "REFUNDING");
        failed.setFailCode("HTTP_500");
        failed.setFailReason("微信退款接口返回状态 500");
        when(refundStateService.beginReview("REF1", 9L, null)).thenReturn(reviewed);
        when(mockRefundGateway.refund(any()))
                .thenReturn(RefundGateway.RefundResult.failed("HTTP_500", "微信退款接口返回状态 500", null));
        when(refundMapper.findByRefundNo("REF1")).thenReturn(failed);

        var response = service.approve("REF1", 9L, null);

        assertEquals("REFUNDING", response.status());
        assertEquals("HTTP_500", response.failCode());
        verify(refundStateService).markFailed("REF1", "HTTP_500", "微信退款接口返回状态 500", null);
        verify(refundSettlementService, never()).markSuccess(anyString(), any());
    }

    @Test
    void approveProcessingKeepsRefundingWithoutFailure() {
        Refund reviewed = refund("REF1", "REFUNDING");
        Refund processing = refund("REF1", "REFUNDING");
        processing.setWxRefundId("WX-REF-1");
        when(refundStateService.beginReview("REF1", 9L, null)).thenReturn(reviewed);
        when(mockRefundGateway.refund(any())).thenReturn(RefundGateway.RefundResult.processing("WX-REF-1"));
        when(refundMapper.findByRefundNo("REF1")).thenReturn(processing);

        var response = service.approve("REF1", 9L, null);

        assertEquals("REFUNDING", response.status());
        verify(refundStateService).markProcessing("REF1", "WX-REF-1");
        verify(refundSettlementService, never()).markSuccess(anyString(), any());
    }

    @Test
    void rejectDelegatesToStateServiceAndReturnsRejected() {
        Refund rejected = refund("REF1", "REJECTED");
        rejected.setRejectReason("超出售后时效");
        when(refundStateService.reject("REF1", 9L, "超出售后时效")).thenReturn(rejected);

        var response = service.reject("REF1", 9L, new RefundRejectRequest(" 超出售后时效 "));

        assertEquals("REJECTED", response.status());
        assertEquals("超出售后时效", response.rejectReason());
        verify(refundStateService).reject("REF1", 9L, "超出售后时效");
    }

    @Test
    void retryOnlyAllowedForFailedRefundingOrFailedStatus() {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class, () -> service.retry("REF1", 9L));
        assertEquals(404, missing.getStatus().value());

        for (String status : List.of("PENDING", "REFUNDING", "REFUNDED", "REJECTED")) {
            Refund current = refund("REF1", status);
            when(refundMapper.findByRefundNo("REF1")).thenReturn(current);
            if ("REFUNDING".equals(status)) {
                BusinessException ex = assertThrows(BusinessException.class, () -> service.retry("REF1", 9L));
                assertEquals(409, ex.getStatus().value());
                assertEquals("INVALID_STATE_TRANSITION", ex.getCode());
            } else {
                BusinessException ex = assertThrows(BusinessException.class, () -> service.retry("REF1", 9L));
                assertEquals(409, ex.getStatus().value(), status);
            }
        }
    }

    @Test
    void retryQueriesFirstAndSettlesWhenAlreadySuccess() {
        Refund failed = refund("REF1", "REFUNDING");
        failed.setFailReason("超时");
        failed.setFailCode("GATEWAY_ERROR");
        Refund refunded = refund("REF1", "REFUNDED");
        when(refundMapper.findByRefundNo("REF1")).thenReturn(failed, refunded);
        when(mockRefundGateway.query("REF1")).thenReturn(RefundGateway.RefundResult.success("MOCK-REF1"));

        var response = service.retry("REF1", 9L);

        assertEquals("REFUNDED", response.status());
        verify(refundStateService).incrementRetry("REF1");
        verify(refundSettlementService).markSuccess("REF1", "MOCK-REF1");
        verify(mockRefundGateway, never()).refund(any());
    }

    @Test
    void retryResubmitsWhenQueryNotSuccess() {
        Refund failed = refund("REF1", "REFUNDING");
        failed.setFailReason("超时");
        failed.setFailCode("GATEWAY_ERROR");
        Refund refunded = refund("REF1", "REFUNDED");
        when(refundMapper.findByRefundNo("REF1")).thenReturn(failed, refunded);
        when(mockRefundGateway.query("REF1"))
                .thenReturn(RefundGateway.RefundResult.failed("HTTP_404", "不存在", null));
        when(mockRefundGateway.refund(any())).thenReturn(RefundGateway.RefundResult.success("MOCK-REF1"));

        var response = service.retry("REF1", 9L);

        assertEquals("REFUNDED", response.status());
        verify(refundStateService).incrementRetry("REF1");
        verify(mockRefundGateway).refund(any());
        verify(refundSettlementService).markSuccess("REF1", "MOCK-REF1");
    }

    @Test
    void listAllSupportsFiveStatusesAndRejectsUnknown() {
        when(refundMapper.findAll("REFUNDED", "ORD1")).thenReturn(List.of(refund("REF1", "REFUNDED")));
        var list = service.listAll(" refunded ", " ORD1 ");
        assertEquals(1, list.size());

        for (String status : List.of("PENDING", "REFUNDING", "REFUNDED", "REJECTED", "FAILED")) {
            service.listAll(status, null);
        }
        BusinessException bad = assertThrows(BusinessException.class, () -> service.listAll("APPROVED", null));
        assertEquals(400, bad.getStatus().value());
    }
}
