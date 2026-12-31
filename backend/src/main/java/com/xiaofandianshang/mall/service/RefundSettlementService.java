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
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 退款成功终结事务：退款单/订单/payment 置为 REFUNDED，仅当申请前订单为 PAID 时回补库存并写 stock_log。
 * 由「退款状态 REFUNDING → REFUNDED 条件更新成功」保证仅执行一次。
 */
@Service
@RequiredArgsConstructor
public class RefundSettlementService {

    private final RefundMapper refundMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ProductMapper productMapper;
    private final ProductSnapshotProvider productSnapshotProvider;
    private final StockLogMapper stockLogMapper;
    private final PaymentMapper paymentMapper;
    private final Clock clock;

    @Transactional
    public boolean markSuccess(String refundNo, String wxRefundId) {
        Refund refund = refundMapper.findByRefundNo(refundNo);
        if (refund == null) {
            return false;
        }
        if (RefundService.STATUS_REFUNDED.equals(refund.getStatus())) {
            return true;
        }
        if (!RefundService.STATUS_REFUNDING.equals(refund.getStatus())
                && !RefundService.STATUS_FAILED.equals(refund.getStatus())) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (refundMapper.markRefunded(refundNo, wxRefundId, now) == 0) {
            Refund latest = refundMapper.findByRefundNo(refundNo);
            return latest != null && RefundService.STATUS_REFUNDED.equals(latest.getStatus());
        }
        int orderUpdated = orderMapper.markRefunded(refund.getOrderNo(), now);
        if (orderUpdated == 0) {
            Order order = orderMapper.findByOrderNo(refund.getOrderNo());
            if (order == null || !OrderService.STATUS_REFUNDED.equals(order.getStatus())) {
                throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "当前订单状态不可完成退款");
            }
        }
        paymentMapper.updateStatusByOrderNo(refund.getOrderNo(), "REFUNDED", now);
        if (OrderService.STATUS_PAID.equals(refund.getPreRefundOrderStatus())) {
            restoreStock(refund, now);
        }
        return true;
    }

    private void restoreStock(Refund refund, LocalDateTime now) {
        for (OrderItem item : orderItemMapper.findByOrderId(refund.getOrderId())) {
            ProductSnapshot snapshot = productSnapshotProvider.lockSnapshot(item.getProductId());
            if (snapshot == null) {
                continue;
            }
            int before = snapshot.stock() == null ? 0 : snapshot.stock();
            productMapper.increaseStock(item.getProductId(), item.getQty(), now);
            stockLogMapper.insert(StockLog.builder()
                    .productId(item.getProductId())
                    .beforeStock(before)
                    .afterStock(before + item.getQty())
                    .delta(item.getQty())
                    .operatorId(null)
                    .reason("REFUND_APPROVED:" + refund.getRefundNo())
                    .createdAt(now)
                    .build());
        }
    }
}
