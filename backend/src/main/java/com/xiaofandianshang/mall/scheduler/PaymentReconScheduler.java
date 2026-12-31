package com.xiaofandianshang.mall.scheduler;

import com.xiaofandianshang.mall.dto.ReconRunResponse;
import com.xiaofandianshang.mall.service.PaymentReconService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;

/**
 * 每日 05:00（Asia/Shanghai）自动对账前一日交易；异常捕获记录告警，不中断调度线程。
 */
@Component
@RequiredArgsConstructor
public class PaymentReconScheduler {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconScheduler.class);

    private final PaymentReconService paymentReconService;
    private final Clock clock;

    @Scheduled(cron = "${app.recon.cron:0 0 5 * * *}", zone = "Asia/Shanghai")
    public void reconcileYesterday() {
        LocalDate bizDate = LocalDate.now(clock).minusDays(1);
        try {
            ReconRunResponse summary = paymentReconService.runForDate(bizDate);
            log.info("RECON_SCHEDULED bizDate={} diffCount={}", bizDate, summary.diffCount());
        } catch (Exception ex) {
            log.error("RECON_SCHEDULED_FAILED bizDate={} error={}", bizDate, ex.getClass().getSimpleName());
        }
    }
}
