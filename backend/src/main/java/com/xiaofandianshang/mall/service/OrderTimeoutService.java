package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ProductSnapshot;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.StockLog;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.StockLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 超时关单：条件取消 PENDING_PAY 订单并在同一事务内回补库存、写入 system stock_log（ORDER_TIMEOUT）。
 */
@Service
@RequiredArgsConstructor
public class OrderTimeoutService {

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ProductSnapshotProvider productSnapshotProvider;
    private final ProductMapper productMapper;
    private final StockLogMapper stockLogMapper;
    private final Clock clock;

    /**
     * @return true 表示本次调用成功关闭了订单；false 表示订单不存在或已被其他路径处理（幂等）。
     */
    @Transactional
    public boolean closeExpiredOrder(String orderNo, LocalDateTime now) {
        if (orderNo == null || orderNo.isBlank()) {
            return false;
        }
        LocalDateTime effectiveNow = now == null ? LocalDateTime.now(clock) : now;
        Order order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            return false;
        }
        if (orderMapper.markCancelledByTimeout(orderNo, effectiveNow) == 0) {
            return false;
        }
        for (OrderItem item : orderItemMapper.findByOrderId(order.getId())) {
            ProductSnapshot snapshot = productSnapshotProvider.lockSnapshot(item.getProductId());
            if (snapshot == null) {
                continue;
            }
            int before = snapshot.stock() == null ? 0 : snapshot.stock();
            productMapper.increaseStock(item.getProductId(), item.getQty(), effectiveNow);
            stockLogMapper.insert(StockLog.builder()
                    .productId(item.getProductId())
                    .beforeStock(before)
                    .afterStock(before + item.getQty())
                    .delta(item.getQty())
                    .operatorId(null)
                    .reason("ORDER_TIMEOUT:" + orderNo)
                    .createdAt(effectiveNow)
                    .build());
        }
        return true;
    }
}
