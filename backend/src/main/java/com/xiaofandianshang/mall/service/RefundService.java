package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.dto.RefundProcessRequest;
import com.xiaofandianshang.mall.dto.RefundRejectRequest;
import com.xiaofandianshang.mall.dto.RefundRequest;
import com.xiaofandianshang.mall.dto.RefundResponse;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.Refund;
import com.xiaofandianshang.mall.repository.OrderMapper;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class RefundService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_REFUNDING = "REFUNDING";
    public static final String STATUS_REFUNDED = "REFUNDED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_FAILED = "FAILED";
    private static final Set<String> STATUSES = Set.of(
            STATUS_PENDING, STATUS_REFUNDING, STATUS_REFUNDED, STATUS_REJECTED, STATUS_FAILED);
    private static final DateTimeFormatter NO_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int REASON_MAX_LENGTH = 255;
    private static final int DESCRIPTION_MAX_LENGTH = 1000;

    private final RefundMapper refundMapper;
    private final OrderMapper orderMapper;
    private final WxPayProperties payProperties;
    private final MockRefundGateway mockRefundGateway;
    private final WechatRefundGateway wechatRefundGateway;
    private final RefundStateService refundStateService;
    private final RefundSettlementService refundSettlementService;
    private final Clock clock;

    @Transactional
    public RefundResponse apply(Long userId, String orderNo, RefundRequest request) {
        Order order = requireOwnOrder(userId, orderNo);
        Map<String, String> errors = new LinkedHashMap<>();
        String reason = request == null || request.reason() == null ? "" : request.reason().strip();
        if (reason.isEmpty() || reason.length() > REASON_MAX_LENGTH) {
            errors.put("reason", "退款原因长度需为 1-" + REASON_MAX_LENGTH + " 个字符");
        }
        String description = request == null || request.description() == null ? "" : request.description().strip();
        if (description.length() > DESCRIPTION_MAX_LENGTH) {
            errors.put("description", "问题描述不能超过 " + DESCRIPTION_MAX_LENGTH + " 个字符");
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        if (refundMapper.findActiveByOrderId(order.getId()) != null
                || OrderService.STATUS_REFUNDING.equals(order.getStatus())) {
            throw stateConflict("该订单已有处理中的退款申请");
        }
        if (!OrderService.STATUS_PAID.equals(order.getStatus())
                && !OrderService.STATUS_SHIPPED.equals(order.getStatus())) {
            throw stateConflict("当前订单状态不支持申请退款");
        }
        String preRefundOrderStatus = order.getStatus();
        LocalDateTime now = LocalDateTime.now(clock);
        Refund refund = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            Refund candidate = Refund.builder()
                    .refundNo(generateRefundNo(now))
                    .orderId(order.getId())
                    .orderNo(order.getOrderNo())
                    .userId(userId)
                    .amountCents(order.getTotalAmountCents())
                    .reason(reason)
                    .description(description)
                    .status(STATUS_PENDING)
                    .preRefundOrderStatus(preRefundOrderStatus)
                    .retryCount(0)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            try {
                refundMapper.insert(candidate);
                refund = candidate;
                break;
            } catch (DuplicateKeyException ex) {
                if (refundMapper.findActiveByOrderId(order.getId()) != null) {
                    throw stateConflict("该订单已有处理中的退款申请");
                }
                // 退款单号冲突时重试
            }
        }
        if (refund == null) {
            throw BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
        }
        if (orderMapper.markRefunding(orderNo, userId) == 0) {
            throw stateConflict("当前订单状态不支持申请退款");
        }
        return toResponse(refundMapper.findByRefundNo(refund.getRefundNo()));
    }

    public List<RefundResponse> listMine(Long userId, String orderNo) {
        String normalizedOrderNo = orderNo == null || orderNo.isBlank() ? null : orderNo.strip();
        return refundMapper.findByUserId(userId, normalizedOrderNo).stream().map(this::toResponse).toList();
    }

    public List<RefundResponse> listAll(String status, String orderNo) {
        String normalizedStatus = null;
        if (status != null && !status.isBlank()) {
            normalizedStatus = status.trim().toUpperCase();
            if (!STATUSES.contains(normalizedStatus)) {
                throw BusinessException.badRequest("退款状态参数不正确");
            }
        }
        String normalizedOrderNo = orderNo == null || orderNo.isBlank() ? null : orderNo.strip();
        return refundMapper.findAll(normalizedStatus, normalizedOrderNo).stream().map(this::toResponse).toList();
    }

    /**
     * 审核通过：阶段 A 事务（PENDING → REFUNDING + 审计）后，事务外调用退款网关并回写结果。
     * 网关失败保持 REFUNDING + failReason/failCode，返回 200 不抛 5xx。
     */
    public RefundResponse approve(String refundNo, Long operatorId, RefundProcessRequest request) {
        Refund reviewed = refundStateService.beginReview(refundNo, operatorId,
                request == null ? null : request.reply());
        return executeGateway(reviewed);
    }

    /**
     * 审核驳回：拒绝理由必填 1-500；退款单 REJECTED、订单回滚至申请前状态、写审计。
     */
    @Transactional
    public RefundResponse reject(String refundNo, Long operatorId, RefundRejectRequest request) {
        String rejectReason = request == null || request.rejectReason() == null
                ? null : request.rejectReason().trim();
        Refund rejected = refundStateService.reject(refundNo, operatorId, rejectReason);
        return toResponse(rejected);
    }

    /**
     * 人工重试：仅 REFUNDING 且存在失败原因（或 FAILED）可重试；先查询再以同一 out_refund_no 重提。
     */
    public RefundResponse retry(String refundNo, Long operatorId) {
        Refund refund = refundMapper.findByRefundNo(refundNo);
        if (refund == null) {
            throw BusinessException.notFound("退款单不存在");
        }
        boolean retryable = (STATUS_REFUNDING.equals(refund.getStatus()) && refund.getFailReason() != null)
                || STATUS_FAILED.equals(refund.getStatus());
        if (!retryable) {
            throw stateConflict("当前退款单不可重试");
        }
        refundStateService.incrementRetry(refundNo);
        RefundGateway gateway = gateway();
        RefundGateway.RefundResult queryResult;
        try {
            queryResult = gateway.query(refundNo);
        } catch (RuntimeException ex) {
            queryResult = null;
        }
        if (queryResult != null) {
            if (queryResult.isSuccess()) {
                refundSettlementService.markSuccess(refundNo, queryResult.wxRefundId());
                return toResponse(refundMapper.findByRefundNo(refundNo));
            }
            if (queryResult.isProcessing()) {
                refundStateService.markProcessing(refundNo, queryResult.wxRefundId());
                return toResponse(refundMapper.findByRefundNo(refundNo));
            }
        }
        return executeGateway(refund);
    }

    private RefundResponse executeGateway(Refund refund) {
        RefundGateway gateway = gateway();
        RefundGateway.RefundResult result;
        try {
            result = gateway.refund(new RefundGateway.RefundCommand(
                    refund.getRefundNo(),
                    refund.getOrderNo(),
                    refund.getAmountCents(),
                    refund.getAmountCents(),
                    refund.getReason(),
                    refund.getOperatorId()));
        } catch (RuntimeException ex) {
            result = RefundGateway.RefundResult.failed("GATEWAY_ERROR", "微信退款调用异常", null);
        }
        if (result == null) {
            result = RefundGateway.RefundResult.failed("GATEWAY_ERROR", "微信退款网关无响应", null);
        }
        if (result.isSuccess()) {
            refundSettlementService.markSuccess(refund.getRefundNo(), result.wxRefundId());
        } else if (result.isProcessing()) {
            refundStateService.markProcessing(refund.getRefundNo(), result.wxRefundId());
        } else {
            refundStateService.markFailed(refund.getRefundNo(), result.failCode(), result.failReason(),
                    result.wxRefundId());
        }
        return toResponse(refundMapper.findByRefundNo(refund.getRefundNo()));
    }

    private RefundGateway gateway() {
        return payProperties.isMock() ? mockRefundGateway : wechatRefundGateway;
    }

    private Order requireOwnOrder(Long userId, String orderNo) {
        Order order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        if (!order.getUserId().equals(userId)) {
            throw BusinessException.forbidden("无权操作该订单");
        }
        return order;
    }

    private String generateRefundNo(LocalDateTime now) {
        String suffix = String.format("%06d", RANDOM.nextInt(1_000_000));
        return "REF" + now.format(NO_FORMATTER) + suffix;
    }

    private BusinessException stateConflict(String message) {
        return BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", message);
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
                refund.getRejectReason(),
                refund.getOperatorId(),
                refund.getReviewedAt(),
                refund.getWxRefundId(),
                refund.getFailReason(),
                refund.getFailCode(),
                refund.getRetryCount(),
                refund.getPreRefundOrderStatus(),
                refund.getRefundedAt(),
                refund.getCreatedAt());
    }
}
