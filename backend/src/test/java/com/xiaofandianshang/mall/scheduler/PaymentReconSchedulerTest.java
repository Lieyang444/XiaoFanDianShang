package com.xiaofandianshang.mall.scheduler;

import com.xiaofandianshang.mall.dto.ReconRunResponse;
import com.xiaofandianshang.mall.service.PaymentReconService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentReconSchedulerTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T21:05:00Z"), ZoneId.of("Asia/Shanghai"));

    @Test
    void reconcileYesterdayRunsForPreviousShanghaiDay() {
        PaymentReconService service = mock(PaymentReconService.class);
        when(service.runForDate(LocalDate.of(2026, 12, 31))).thenReturn(
                new ReconRunResponse(LocalDate.of(2026, 12, 31), 1, 1, 1, 0, 0, 0, 0, 5, "SUCCESS"));

        new PaymentReconScheduler(service, clock).reconcileYesterday();

        verify(service).runForDate(LocalDate.of(2026, 12, 31));
    }

    @Test
    void schedulerSwallowsFailuresSoThreadKeepsRunning() {
        PaymentReconService service = mock(PaymentReconService.class);
        when(service.runForDate(LocalDate.of(2026, 12, 31))).thenThrow(new IllegalStateException("boom"));

        assertDoesNotThrow(() -> new PaymentReconScheduler(service, clock).reconcileYesterday());
        verify(service).runForDate(LocalDate.of(2026, 12, 31));
    }
}
