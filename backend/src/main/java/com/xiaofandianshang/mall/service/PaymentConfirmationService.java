package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ConfirmPaymentCommand;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Payment;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.PaymentMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 支付入账确认：payment 唯一约束幂等落库、条件推进订单 PENDING_PAY→PAID 并累计销量一次，
 * 关单后迟到支付标记 PAID_AFTER_CANCELLED 异常并告警、金额异常标记 PAYMENT_MISMATCH。
 */
@Service
@RequiredArgsConstructor
public class PaymentConfirmationService {

    private static final Logger log = LoggerFactory.getLogger(PaymentConfirmationService.class);
    private static final int MAX_RAW_CALLBACK_LENGTH = 64 * 1024;
    public static final String REASON_PAID_AFTER_CANCELLED = "PAID_AFTER_CANCELLED";
    public static final String REASON_PAYMENT_MISMATCH = "PAYMENT_MISMATCH";

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ProductMapper productMapper;
    private final PaymentMapper paymentMapper;
    private final Clock clock;
    private final FunnelEventService funnelEventService;
    private final AlertService alertService;

    @Transactional
    public void confirm(ConfirmPaymentCommand command) {
        if (command == null || command.orderNo() == null || command.transactionId() == null) {
            return;
        }
        String orderNo = command.orderNo();
        String transactionId = command.transactionId();
        Payment existingByTransaction = paymentMapper.findByTransactionId(transactionId);
        if (existingByTransaction != null) {
            if (!orderNo.equals(existingByTransaction.getOrderNo())) {
                log.error("PAYMENT_IDEMPOTENCY_CONFLICT transactionId={} orderNo={} existingOrderNo={}",
                        transactionId, orderNo, existingByTransaction.getOrderNo());
            }
            return;
        }
        Order order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            log.error("PAYMENT_CONFIRM_ORDER_NOT_FOUND orderNo={} transactionId={}", orderNo, transactionId);
            return;
        }
        Payment existingByOrder = paymentMapper.findByOrderNo(orderNo);
        if (existingByOrder != null) {
            if (!transactionId.equals(existingByOrder.getTransactionId())) {
                log.error("PAYMENT_DUPLICATE_TRANSACTION orderNo={} existingTransactionId={} newTransactionId={}",
                        orderNo, existingByOrder.getTransactionId(), transactionId);
            }
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime paidAt = command.paidAt() == null ? now : command.paidAt();
        try {
            paymentMapper.insert(Payment.builder()
                    .orderId(order.getId())
                    .orderNo(orderNo)
                    .transactionId(transactionId)
                    .amountCents(command.amountCents() == null ? order.getTotalAmountCents() : command.amountCents())
                    .payChannel("WECHAT")
                    .status("SUCCESS")
                    .paidAt(paidAt)
                    .rawCallback(limitRawCallback(command.rawCallback()))
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
        } catch (DuplicateKeyException ex) {
            // 并发重复回调：唯一约束兜底，幂等返回
            log.warn("PAYMENT_CONFIRM_DUPLICATE orderNo={} transactionId={}", orderNo, transactionId);
            return;
        }
        if (OrderService.STATUS_CANCELLED.equals(order.getStatus())) {
            orderMapper.markAbnormal(orderNo, REASON_PAID_AFTER_CANCELLED, now);
            alertService.paymentAbnormal(REASON_PAID_AFTER_CANCELLED, orderNo, transactionId, command.amountCents());
            return;
        }
        if (OrderService.STATUS_PENDING_PAY.equals(order.getStatus())) {
            long otherPaidBefore = orderMapper.countOtherPaidOrders(order.getUserId(), order.getId());
            int updated = orderMapper.markPaidByPayment(orderNo, "WECHAT", paidAt, now);
            if (updated == 1) {
                List<OrderItem> items = orderItemMapper.findByOrderId(order.getId());
                for (OrderItem item : items) {
                    productMapper.increaseSales(item.getProductId(), item.getQty());
                }
                Long productId = items.isEmpty() ? null : items.get(0).getProductId();
                funnelEventService.recordServerEvent(FunnelEventService.TYPE_PAY_SUCCESS,
                        order.getUserId(), orderNo, productId, now);
                if (otherPaidBefore > 0) {
                    funnelEventService.recordServerEvent(FunnelEventService.TYPE_REPURCHASE,
                            order.getUserId(), orderNo, productId, now);
                }
                return;
            }
            Order current = orderMapper.findByOrderNo(orderNo);
            if (current != null && OrderService.STATUS_CANCELLED.equals(current.getStatus())) {
                orderMapper.markAbnormal(orderNo, REASON_PAID_AFTER_CANCELLED, now);
                alertService.paymentAbnormal(REASON_PAID_AFTER_CANCELLED, orderNo, transactionId, command.amountCents());
            }
            return;
        }
        log.warn("PAYMENT_LATE_NOTICE orderNo={} transactionId={} orderStatus={}",
                orderNo, transactionId, order.getStatus());
    }

    @Transactional
    public void recordAnomaly(String orderNo, String transactionId, Long amountCents, String rawCallback, String reason) {
        if (orderNo == null || orderNo.isBlank() || transactionId == null || transactionId.isBlank()) {
            log.error("PAYMENT_ANOMALY_MISSING_FIELDS reason={} orderNo={}", reason, orderNo);
            return;
        }
        if (paymentMapper.findByTransactionId(transactionId) != null) {
            return;
        }
        Order order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            log.error("PAYMENT_ANOMALY_ORDER_NOT_FOUND reason={} orderNo={} transactionId={} amountCents={}",
                    reason, orderNo, transactionId, amountCents);
            return;
        }
        if (paymentMapper.findByOrderNo(orderNo) != null) {
            log.error("PAYMENT_ANOMALY_ORDER_ALREADY_PAID reason={} orderNo={} transactionId={} amountCents={}",
                    reason, orderNo, transactionId, amountCents);
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Long orderAmount = order.getTotalAmountCents();
        long recordedAmount = amountCents != null && amountCents > 0
                ? amountCents
                : (orderAmount != null && orderAmount > 0 ? orderAmount : 1L);
        try {
            paymentMapper.insert(Payment.builder()
                    .orderId(order.getId())
                    .orderNo(orderNo)
                    .transactionId(transactionId)
                    .amountCents(recordedAmount)
                    .payChannel("WECHAT")
                    .status("EXCEPTION")
                    .paidAt(now)
                    .rawCallback(limitRawCallback(rawCallback))
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
        } catch (DuplicateKeyException ex) {
            log.warn("PAYMENT_ANOMALY_DUPLICATE orderNo={} transactionId={}", orderNo, transactionId);
            return;
        }
        orderMapper.markAbnormal(orderNo, reason, now);
        alertService.paymentAbnormal(reason, orderNo, transactionId, amountCents);
    }

    /**
     * 原始回调报文长度保护：超过 64KB 时转存为等价的合法 JSON 摘要并告警，避免超限或非法 JSON 落库。
     */
    private String limitRawCallback(String rawCallback) {
        if (rawCallback == null) {
            return null;
        }
        if (rawCallback.length() <= MAX_RAW_CALLBACK_LENGTH) {
            return rawCallback;
        }
        log.warn("PAYMENT_RAW_CALLBACK_TRUNCATED originalLength={}", rawCallback.length());
        return "{\"truncated\":true,\"originalLength\":" + rawCallback.length() + "}";
    }
}
