package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.entity.Refund;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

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

class RefundStateServiceTest {

    private RefundMapper refundMapper;
    private OrderMapper orderMapper;
    private AuditService auditService;
    private AlertService alertService;
    private RefundStateService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));

    @BeforeEach
    void setUp() {
        refundMapper = mock(RefundMapper.class);
        orderMapper = mock(OrderMapper.class);
        auditService = mock(AuditService.class);
        alertService = mock(AlertService.class);
        service = new RefundStateService(refundMapper, orderMapper, auditService, alertService, clock);
    }

    private Refund refund(String status) {
        return Refund.builder().id(9L).refundNo("REF1").orderId(100L).orderNo("ORD1").userId(1L)
                .amountCents(15800L).status(status).preRefundOrderStatus("PAID").build();
    }

    @Test
    void beginReviewMovesPendingToRefundingAndWritesApproveAudit() {
        when(refundMapper.markReviewing(eq("REF1"), eq(9L), eq("同意退款"), any())).thenReturn(1);
        Refund reviewing = refund("REFUNDING");
        reviewing.setOperatorId(9L);
        reviewing.setReply("同意退款");
        reviewing.setReviewedAt(LocalDateTime.now(clock));
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("PENDING"), reviewing);

        Refund result = service.beginReview("REF1", 9L, " 同意退款 ");

        assertEquals("REFUNDING", result.getStatus());
        assertEquals(9L, result.getOperatorId());
        verify(auditService).record(eq(9L), eq("REFUND_APPROVE"), eq("REFUND"), eq(9L), any(Map.class), any(Map.class));
    }

    @Test
    void beginReviewRejectsNonPendingOrMissing() {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(null);
        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.beginReview("REF1", 9L, null)).getStatus().value());

        when(refundMapper.findByRefundNo("REF2")).thenReturn(refund("REFUNDED"));
        BusinessException conflict = assertThrows(BusinessException.class,
                () -> service.beginReview("REF2", 9L, null));
        assertEquals(409, conflict.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", conflict.getCode());
        verify(auditService, never()).record(any(), anyString(), anyString(), any(), any(), any());
    }

    @Test
    void rejectValidatesReasonAndRollsBackOrderWithAudit() {
        BusinessException missingReason = assertThrows(BusinessException.class,
                () -> service.reject("REF1", 9L, "  "));
        assertEquals(400, missingReason.getStatus().value());
        assertTrue(missingReason.getFieldErrors().containsKey("rejectReason"));

        BusinessException tooLong = assertThrows(BusinessException.class,
                () -> service.reject("REF1", 9L, "x".repeat(501)));
        assertTrue(tooLong.getFieldErrors().containsKey("rejectReason"));

        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("PENDING"));
        when(refundMapper.markRejected(eq("REF1"), eq("超出售后时效"), eq(9L), any())).thenReturn(1);
        when(orderMapper.revertRefund(eq("ORD1"), eq("PAID"), any())).thenReturn(1);
        Refund rejected = refund("REJECTED");
        rejected.setRejectReason("超出售后时效");
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("PENDING"), rejected);

        Refund result = service.reject("REF1", 9L, " 超出售后时效 ");

        assertEquals("REJECTED", result.getStatus());
        assertEquals("超出售后时效", result.getRejectReason());
        verify(orderMapper).revertRefund(eq("ORD1"), eq("PAID"), any());
        verify(auditService).record(eq(9L), eq("REFUND_REJECT"), eq("REFUND"), eq(9L), any(Map.class), any(Map.class));
    }

    @Test
    void rejectConflictWhenOrderCannotRollback() {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("PENDING"));
        when(refundMapper.markRejected(eq("REF1"), eq("不符合条件"), eq(9L), any())).thenReturn(1);
        when(orderMapper.revertRefund(eq("ORD1"), eq("PAID"), any())).thenReturn(0);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.reject("REF1", 9L, "不符合条件"));
        assertEquals(409, ex.getStatus().value());
        verify(auditService, never()).record(any(), anyString(), anyString(), any(), any(), any());
    }

    @Test
    void markFailedRecordsFailureAndEmitsAlert() {
        when(refundMapper.markFailed(eq("REF1"), eq("HTTP_500"), eq("微信退款接口返回状态 500"), eq(null), any()))
                .thenReturn(1);
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("REFUNDING"));

        service.markFailed("REF1", "HTTP_500", "微信退款接口返回状态 500", null);

        verify(refundMapper).markFailed(eq("REF1"), eq("HTTP_500"), eq("微信退款接口返回状态 500"), eq(null), any());
        verify(alertService).refundFailed("REF1", "ORD1", "HTTP_500", "微信退款接口返回状态 500");
    }
}
