package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.dto.ConfirmPaymentCommand;
import com.xiaofandianshang.mall.dto.PayParamsResponse;
import com.xiaofandianshang.mall.dto.PayResponse;
import com.xiaofandianshang.mall.dto.PaymentResponse;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Payment;
import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.PaymentMapper;
import com.xiaofandianshang.mall.repository.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 发起支付（F3.3）与运营支付流水查询（US-3）。
 */
@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final String PAYMENT_WECHAT = "WECHAT";
    private static final Set<String> PAYMENT_STATUSES = Set.of("SUCCESS", "EXCEPTION", "REFUNDED");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final UserMapper userMapper;
    private final PaymentMapper paymentMapper;
    private final MockPayGateway mockPayGateway;
    private final WechatPayGateway wechatPayGateway;
    private final WxPayProperties payProperties;
    private final PaymentConfirmationService paymentConfirmationService;
    private final OrderTimeoutService orderTimeoutService;
    private final OrderService orderService;
    private final Clock clock;

    public PayResponse pay(Long userId, String orderNo, String paymentMethod) {
        Order order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        if (!order.getUserId().equals(userId)) {
            throw BusinessException.forbidden("无权操作该订单");
        }
        if (!OrderService.STATUS_PENDING_PAY.equals(order.getStatus())) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "当前订单状态不可支付");
        }
        String method = paymentMethod == null || paymentMethod.isBlank()
                ? PAYMENT_WECHAT : paymentMethod.trim().toUpperCase();
        if (!PAYMENT_WECHAT.equals(method)) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                    Map.of("paymentMethod", "不支持的支付方式"));
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (order.getExpiresAt() != null && !now.isBefore(order.getExpiresAt())) {
            orderTimeoutService.closeExpiredOrder(orderNo, now);
            throw BusinessException.of(HttpStatus.CONFLICT, "ORDER_EXPIRED", "订单已过期");
        }
        User user = userMapper.findById(userId);
        String openid = user == null ? null : user.getOpenid();
        PayGateway gateway = payProperties.isMock() ? mockPayGateway : wechatPayGateway;
        PayParamsResponse payParams = gateway.prepay(new PayPrepayCommand(
                orderNo,
                order.getTotalAmountCents(),
                resolveDescription(order),
                openid,
                payProperties.getWxpay() == null ? null : payProperties.getWxpay().getAppid()));
        if (payProperties.isMock()) {
            String transactionId = "MOCK-" + orderNo + "-" + randomSuffix();
            String rawCallback = "{\"mock\":true,\"orderNo\":\"" + orderNo + "\",\"transactionId\":\""
                    + transactionId + "\"}";
            paymentConfirmationService.confirm(new ConfirmPaymentCommand(
                    orderNo, transactionId, order.getTotalAmountCents(), now, rawCallback));
        }
        return new PayResponse(orderService.getByOrderNo(userId, orderNo), payParams);
    }

    public List<PaymentResponse> listAdmin(String orderNo, String transactionId, String status) {
        String normalizedOrderNo = orderNo == null || orderNo.isBlank() ? null : orderNo.trim();
        String normalizedTransactionId = transactionId == null || transactionId.isBlank() ? null : transactionId.trim();
        String normalizedStatus = null;
        if (status != null && !status.isBlank()) {
            normalizedStatus = status.trim().toUpperCase();
            if (!PAYMENT_STATUSES.contains(normalizedStatus)) {
                throw BusinessException.badRequest("支付状态参数不正确");
            }
        }
        return paymentMapper.findAdmin(normalizedOrderNo, normalizedTransactionId, normalizedStatus).stream()
                .map(this::toResponse)
                .toList();
    }

    public List<PaymentResponse> listByOrderIds(List<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return List.of();
        }
        return paymentMapper.findByOrderIds(orderIds).stream().map(this::toResponse).toList();
    }

    private PaymentResponse toResponse(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getOrderId(),
                payment.getOrderNo(),
                payment.getTransactionId(),
                payment.getAmountCents(),
                payment.getPayChannel(),
                payment.getStatus(),
                payment.getPaidAt(),
                payment.getCreatedAt());
    }

    private String resolveDescription(Order order) {
        List<OrderItem> items = orderItemMapper.findByOrderId(order.getId());
        if (items != null && !items.isEmpty() && items.get(0).getProductTitle() != null
                && !items.get(0).getProductTitle().isBlank()) {
            return items.get(0).getProductTitle();
        }
        return "订单 " + order.getOrderNo();
    }

    private String randomSuffix() {
        byte[] bytes = new byte[6];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
