package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.RefundProcessRequest;
import com.xiaofandianshang.mall.dto.RefundRequest;
import com.xiaofandianshang.mall.dto.RefundResponse;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Refund;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class RefundService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    private static final Set<String> STATUSES = Set.of(STATUS_PENDING, STATUS_APPROVED);
    private static final DateTimeFormatter NO_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RefundMapper refundMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ProductMapper productMapper;
    private final Clock clock;

    @Transactional
    public RefundResponse apply(Long userId, String orderNo, RefundRequest request) {
        Order order = orderMapper.findByOrderNoAndUser(orderNo, userId);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        if (!OrderService.STATUS_PAID.equals(order.getStatus())
                && !OrderService.STATUS_SHIPPED.equals(order.getStatus())) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "当前订单状态不支持申请退款");
        }
        Map<String, String> errors = new java.util.LinkedHashMap<>();
        String reason = request.reason() == null ? "" : request.reason().strip();
        if (reason.isEmpty() || reason.length() > 255) {
            errors.put("reason", "退款原因长度需为 1-255 个字符");
        }
        String description = request.description() == null ? "" : request.description().strip();
        if (description.length() > 1000) {
            errors.put("description", "问题描述不能超过 1000 个字符");
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        if (refundMapper.findByOrderId(order.getId()) != null) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "该订单已存在退款单");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Refund refund = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            String refundNo = generateRefundNo(now);
            Refund candidate = Refund.builder()
                    .refundNo(refundNo)
                    .orderId(order.getId())
                    .orderNo(order.getOrderNo())
                    .userId(userId)
                    .amountCents(order.getTotalAmountCents())
                    .reason(reason)
                    .description(description)
                    .status(STATUS_PENDING)
                    .createdAt(now)
                    .build();
            try {
                refundMapper.insert(candidate);
                refund = candidate;
                break;
            } catch (DuplicateKeyException ex) {
                // 生成单号冲突时重试
            }
        }
        if (refund == null) {
            throw BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
        }
        if (orderMapper.markRefunding(orderNo, userId) == 0) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "当前订单状态不支持申请退款");
        }
        return toResponse(refundMapper.findByRefundNo(refund.getRefundNo()));
    }

    public List<RefundResponse> listMine(Long userId) {
        return refundMapper.findByUserId(userId).stream().map(this::toResponse).toList();
    }

    public List<RefundResponse> listAll(String status) {
        String normalized = status == null || status.isBlank() ? null : status.trim().toUpperCase();
        if (normalized != null && !STATUSES.contains(normalized)) {
            throw BusinessException.badRequest("退款状态参数不正确");
        }
        return refundMapper.findAll(normalized).stream().map(this::toResponse).toList();
    }

    @Transactional
    public RefundResponse approve(String refundNo, RefundProcessRequest request) {
        Refund refund = refundMapper.findByRefundNo(refundNo);
        if (refund == null) {
            throw BusinessException.notFound("退款单不存在");
        }
        if (!STATUS_PENDING.equals(refund.getStatus())) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "该退款单已处理");
        }
        String reply = request != null && request.reply() != null && !request.reply().isBlank()
                ? request.reply().strip()
                : "退款已原路退回";
        if (reply.length() > 500) {
            throw BusinessException.badRequest("回复内容不能超过 500 个字符");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (refundMapper.markApproved(refundNo, reply, now) == 0) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "该退款单已处理");
        }
        if (orderMapper.markRefunded(refund.getOrderNo(), now) == 0) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "当前订单状态不可完成退款");
        }
        for (OrderItem item : orderItemMapper.findByOrderId(refund.getOrderId())) {
            productMapper.increaseStock(item.getProductId(), item.getQuantity());
        }
        return toResponse(refundMapper.findByRefundNo(refundNo));
    }

    private String generateRefundNo(LocalDateTime now) {
        String suffix = String.format("%06d", RANDOM.nextInt(1_000_000));
        return "REF" + now.format(NO_FORMATTER) + suffix;
    }

    private RefundResponse toResponse(Refund refund) {
        return new RefundResponse(
                refund.getId(),
                refund.getRefundNo(),
                refund.getOrderId(),
                refund.getOrderNo(),
                refund.getUserId(),
                refund.getUsername(),
                refund.getAmountCents(),
                refund.getReason(),
                refund.getDescription(),
                refund.getStatus(),
                refund.getReply(),
                refund.getCreatedAt(),
                refund.getProcessedAt());
    }
}
