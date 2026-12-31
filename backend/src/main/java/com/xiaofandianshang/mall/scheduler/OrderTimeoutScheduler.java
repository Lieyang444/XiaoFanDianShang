package com.xiaofandianshang.mall.scheduler;

import com.xiaofandianshang.mall.config.OrderProperties;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.service.OrderTimeoutService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 超时关单定时任务：批量扫描 PENDING_PAY 且 expires_at <= now 的订单，逐单独立事务关闭（单笔异常隔离、多实例幂等）。
 */
@Component
@RequiredArgsConstructor
public class OrderTimeoutScheduler {

    private static final Logger log = LoggerFactory.getLogger(OrderTimeoutScheduler.class);

    private final OrderMapper orderMapper;
    private final OrderTimeoutService orderTimeoutService;
    private final OrderProperties orderProperties;
    private final Clock clock;

    @Scheduled(fixedDelayString = "${app.order.close-scan-interval-ms:60000}")
    public void closeExpiredOrders() {
        LocalDateTime now = LocalDateTime.now(clock);
        int batchSize = Math.max(1, orderProperties.getCloseBatchSize());
        List<Order> expired;
        try {
            expired = orderMapper.findExpiredPending(now, batchSize);
        } catch (Exception ex) {
            log.error("ORDER_TIMEOUT_SCAN_ERROR error={}", ex.getClass().getSimpleName());
            return;
        }
        if (expired == null || expired.isEmpty()) {
            return;
        }
        int closed = 0;
        for (Order order : expired) {
            try {
                if (orderTimeoutService.closeExpiredOrder(order.getOrderNo(), now)) {
                    closed++;
                }
            } catch (Exception ex) {
                log.error("ORDER_TIMEOUT_CLOSE_ERROR orderNo={} error={}",
                        order.getOrderNo(), ex.getClass().getSimpleName());
            }
        }
        if (closed > 0) {
            log.info("ORDER_TIMEOUT_CLOSED count={}", closed);
        }
    }
}
