package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.entity.Payment;
import com.xiaofandianshang.mall.entity.ReconDiff;
import com.xiaofandianshang.mall.repository.PaymentMapper;
import com.xiaofandianshang.mall.repository.ReconDiffMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentReconServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private final LocalDate yesterday = LocalDate.of(2026, 12, 30);
    private PaymentMapper paymentMapper;
    private ReconDiffMapper reconDiffMapper;
    private WxPayProperties properties;
    private MockPayBillGateway mockBill;
    private WechatPayBillGateway realBill;
    private AlertService alertService;
    private PaymentReconService service;

    @BeforeEach
    void setUp() {
        paymentMapper = mock(PaymentMapper.class);
        reconDiffMapper = mock(ReconDiffMapper.class);
        properties = new WxPayProperties();
        properties.setMock(true);
        mockBill = mock(MockPayBillGateway.class);
        realBill = mock(WechatPayBillGateway.class);
        alertService = mock(AlertService.class);
        service = new PaymentReconService(paymentMapper, reconDiffMapper, properties, mockBill, realBill,
                alertService, clock);
    }

    private Payment payment(String txId, String orderNo, long amount) {
        return Payment.builder().id(1L).orderId(10L).orderNo(orderNo).transactionId(txId)
                .amountCents(amount).paidAt(LocalDateTime.of(2026, 12, 30, 10, 0)).build();
    }

    private ReconDiff diff(Long id, String status) {
        return ReconDiff.builder().id(id).bizDate(yesterday).transactionId("WX-1").orderNo("ORD1")
                .diffType("LOCAL_ONLY").status(status).createdAt(LocalDateTime.of(2026, 12, 31, 5, 0))
                .updatedAt(LocalDateTime.of(2026, 12, 31, 5, 0)).build();
    }

    @Test
    void runForDateDetectsMatchedAndThreeDiffTypesWithAlerts() {
        when(mockBill.fetchTradeBill(yesterday)).thenReturn(List.of(
                new PayBillGateway.TradeBillRow("WX-1", "ORD1", 100L),
                new PayBillGateway.TradeBillRow("WX-3", "ORD3", 300L),
                new PayBillGateway.TradeBillRow("WX-4", "ORD4", 400L)));
        when(paymentMapper.findByPaidAtRange(yesterday.atStartOfDay(), yesterday.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(payment("WX-1", "ORD1", 100L), payment("WX-2", "ORD2", 200L),
                        payment("WX-4", "ORD4", 450L)));

        var result = service.runForDate(yesterday);

        assertEquals(yesterday, result.bizDate());
        assertEquals(3, result.localCount());
        assertEquals(3, result.wechatCount());
        assertEquals(1, result.matchedCount());
        assertEquals(3, result.diffCount());
        assertEquals(1, result.localOnlyCount());
        assertEquals(1, result.wxOnlyCount());
        assertEquals(1, result.amountMismatchCount());
        assertEquals("SUCCESS", result.status());
        ArgumentCaptor<ReconDiff> captor = ArgumentCaptor.forClass(ReconDiff.class);
        verify(reconDiffMapper, times(3)).insert(captor.capture());
        assertEquals(List.of("LOCAL_ONLY", "AMOUNT_MISMATCH", "WX_ONLY"),
                captor.getAllValues().stream().map(ReconDiff::getDiffType).toList());
        assertEquals(200L, captor.getAllValues().get(0).getLocalAmountCents());
        assertEquals(null, captor.getAllValues().get(0).getWxAmountCents());
        assertEquals(450L, captor.getAllValues().get(1).getLocalAmountCents());
        assertEquals(400L, captor.getAllValues().get(1).getWxAmountCents());
        assertEquals(300L, captor.getAllValues().get(2).getWxAmountCents());
        assertEquals("OPEN", captor.getAllValues().get(0).getStatus());
        verify(alertService, times(3)).reconDiff(anyString(), anyString(), anyString(), anyString(), any(), any());
        verify(alertService, never()).reconFailed(anyString(), anyString(), anyString());
    }

    @Test
    void rerunIsIdempotentAndPreservesExistingStatusWithoutNewAlerts() {
        when(mockBill.fetchTradeBill(yesterday)).thenReturn(List.of());
        when(paymentMapper.findByPaidAtRange(yesterday.atStartOfDay(), yesterday.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(payment("WX-2", "ORD2", 200L)));
        ReconDiff resolved = diff(9L, "RESOLVED");
        when(reconDiffMapper.findByUnique(yesterday, "WX-2", "LOCAL_ONLY")).thenReturn(resolved);

        var result = service.runForDate(yesterday);

        assertEquals(1, result.diffCount());
        assertEquals(1, result.localOnlyCount());
        verify(reconDiffMapper, never()).insert(any());
        verify(alertService, never()).reconDiff(anyString(), anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void duplicateKeyOnInsertIsTreatedAsExisting() {
        when(mockBill.fetchTradeBill(yesterday)).thenReturn(List.of());
        when(paymentMapper.findByPaidAtRange(yesterday.atStartOfDay(), yesterday.plusDays(1).atStartOfDay()))
                .thenReturn(List.of(payment("WX-2", "ORD2", 200L)));
        when(reconDiffMapper.findByUnique(any(), anyString(), anyString())).thenReturn(null);
        when(reconDiffMapper.insert(any())).thenThrow(new DuplicateKeyException("dup"));

        var result = service.runForDate(yesterday);

        assertEquals(1, result.diffCount());
        verify(alertService, never()).reconDiff(anyString(), anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void billFetchFailureAlertsAndThrows502WithoutWritingDiffs() {
        when(mockBill.fetchTradeBill(yesterday)).thenThrow(new IllegalStateException("boom"));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.runForDate(yesterday));

        assertEquals(502, ex.getStatus().value());
        assertEquals("RECON_BILL_FETCH_FAILED", ex.getCode());
        verify(alertService).reconFailed("2026-12-30", "RECON_BILL_FETCH_FAILED", "微信账单获取失败");
        verify(paymentMapper, never()).findByPaidAtRange(any(), any());
        verify(reconDiffMapper, never()).insert(any());
    }

    @Test
    void runManualDefaultsToYesterdayAndValidatesBizDate() {
        when(mockBill.fetchTradeBill(yesterday)).thenReturn(List.of());
        when(paymentMapper.findByPaidAtRange(any(), any())).thenReturn(List.of());

        assertEquals(yesterday, service.runManual(null).bizDate());
        assertEquals(LocalDate.of(2026, 12, 29), service.runManual(" 2026-12-29 ").bizDate());

        BusinessException badFormat = assertThrows(BusinessException.class, () -> service.runManual("2026/12/29"));
        assertEquals(400, badFormat.getStatus().value());
        assertTrue(badFormat.getFieldErrors().containsKey("bizDate"));

        BusinessException today = assertThrows(BusinessException.class, () -> service.runManual("2026-12-31"));
        assertTrue(today.getFieldErrors().containsKey("bizDate"));
        assertEquals(400, today.getStatus().value());
    }

    @Test
    void resolveIsIdempotentAndHandlesMissing() {
        when(reconDiffMapper.findById(1L)).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class, () -> service.resolve(1L));
        assertEquals(404, missing.getStatus().value());

        ReconDiff open = diff(2L, "OPEN");
        ReconDiff resolved = diff(2L, "RESOLVED");
        when(reconDiffMapper.findById(2L)).thenReturn(open, resolved);
        when(reconDiffMapper.markResolved(eq(2L), any())).thenReturn(1);
        var result = service.resolve(2L);
        assertEquals("RESOLVED", result.status());
        assertEquals(LocalDateTime.of(2026, 12, 31, 5, 0), result.updatedAt());
        verify(reconDiffMapper).markResolved(2L, LocalDateTime.of(2026, 12, 31, 13, 45));

        ReconDiff already = diff(3L, "RESOLVED");
        when(reconDiffMapper.findById(3L)).thenReturn(already);
        assertEquals("RESOLVED", service.resolve(3L).status());
        verify(reconDiffMapper, never()).markResolved(eq(3L), any());
    }

    @Test
    void listDiffsValidatesAndClampsPagination() {
        when(reconDiffMapper.countAdmin(LocalDate.of(2026, 12, 30), "OPEN", "LOCAL_ONLY")).thenReturn(1L);
        when(reconDiffMapper.findAdmin(LocalDate.of(2026, 12, 30), "OPEN", "LOCAL_ONLY", 0, 50))
                .thenReturn(List.of(diff(1L, "OPEN")));

        var page = service.listDiffs(" 2026-12-30 ", "open", "local_only", 1, 999);
        assertEquals(1, page.items().size());
        assertEquals(50, page.size());
        verify(reconDiffMapper).findAdmin(LocalDate.of(2026, 12, 30), "OPEN", "LOCAL_ONLY", 0, 50);

        BusinessException invalid = assertThrows(BusinessException.class,
                () -> service.listDiffs("bad-date", "UNKNOWN", "OTHER", 0, 0));
        assertEquals(400, invalid.getStatus().value());
        assertTrue(invalid.getFieldErrors().containsKey("bizDate"));
        assertTrue(invalid.getFieldErrors().containsKey("status"));
        assertTrue(invalid.getFieldErrors().containsKey("diffType"));
        assertTrue(invalid.getFieldErrors().containsKey("page"));
        assertTrue(invalid.getFieldErrors().containsKey("size"));
    }
}
