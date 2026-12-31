package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.entity.Refund;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 退款单状态迁移事务：审核通过（阶段 A，含 REFUND_APPROVE 审计）、驳回（含 REFUND_REJECT 审计与订单回滚）、
 * 处理中/失败回写、重试计数。全部使用带原状态条件的原子更新。
 */
@Service
@RequiredArgsConstructor
public class RefundStateService {

    private static final int REPLY_MAX_LENGTH = 500;
    private static final int REJECT_REASON_MAX_LENGTH = 500;
    private static final String DEFAULT_APPROVE_REPLY = "退款已原路退回";

    private final RefundMapper refundMapper;
    private final OrderMapper orderMapper;
    private final AuditService auditService;
    private final AlertService alertService;
    private final Clock clock;

    @Transactional
    public Refund beginReview(String refundNo, Long operatorId, String replyRaw) {
        Refund refund = refundMapper.findByRefundNo(refundNo);
        if (refund == null) {
            throw BusinessException.notFound("退款单不存在");
        }
        if (!RefundService.STATUS_PENDING.equals(refund.getStatus())) {
            throw stateConflict("该退款单已处理");
        }
        String reply = replyRaw == null || replyRaw.isBlank() ? DEFAULT_APPROVE_REPLY : replyRaw.strip();
        if (reply.length() > REPLY_MAX_LENGTH) {
            Map<String, String> errors = new LinkedHashMap<>();
            errors.put("reply", "回复内容不能超过 " + REPLY_MAX_LENGTH + " 个字符");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (refundMapper.markReviewing(refundNo, operatorId, reply, now) == 0) {
            throw stateConflict("该退款单已处理");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("status", RefundService.STATUS_PENDING);
        before.put("refundNo", refund.getRefundNo());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", RefundService.STATUS_REFUNDING);
        after.put("refundNo", refund.getRefundNo());
        after.put("orderNo", refund.getOrderNo());
        after.put("reply", reply);
        auditService.record(operatorId, AuditService.ACTION_REFUND_APPROVE, AuditService.TARGET_REFUND,
                refund.getId(), before, after);
        return refundMapper.findByRefundNo(refundNo);
    }

    @Transactional
    public Refund reject(String refundNo, Long operatorId, String rejectReasonRaw) {
        String rejectReason = rejectReasonRaw == null ? "" : rejectReasonRaw.strip();
        Map<String, String> errors = new LinkedHashMap<>();
        if (rejectReason.isEmpty() || rejectReason.length() > REJECT_REASON_MAX_LENGTH) {
            errors.put("rejectReason", "驳回理由长度需为 1-" + REJECT_REASON_MAX_LENGTH + " 个字符");
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        Refund refund = refundMapper.findByRefundNo(refundNo);
        if (refund == null) {
            throw BusinessException.notFound("退款单不存在");
        }
        if (!RefundService.STATUS_PENDING.equals(refund.getStatus())) {
            throw stateConflict("该退款单已处理");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (refundMapper.markRejected(refundNo, rejectReason, operatorId, now) == 0) {
            throw stateConflict("该退款单已处理");
        }
        String preStatus = refund.getPreRefundOrderStatus() == null
                ? OrderService.STATUS_PAID
                : refund.getPreRefundOrderStatus();
        if (orderMapper.revertRefund(refund.getOrderNo(), preStatus, now) == 0) {
            throw stateConflict("当前订单状态不可回滚");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("status", RefundService.STATUS_PENDING);
        before.put("refundNo", refund.getRefundNo());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", RefundService.STATUS_REJECTED);
        after.put("refundNo", refund.getRefundNo());
        after.put("orderNo", refund.getOrderNo());
        after.put("rejectReason", rejectReason);
        auditService.record(operatorId, AuditService.ACTION_REFUND_REJECT, AuditService.TARGET_REFUND,
                refund.getId(), before, after);
        return refundMapper.findByRefundNo(refundNo);
    }

    @Transactional
    public void markProcessing(String refundNo, String wxRefundId) {
        refundMapper.markProcessing(refundNo, wxRefundId, LocalDateTime.now(clock));
    }

    @Transactional
    public void markFailed(String refundNo, String failCode, String failReason, String wxRefundId) {
        String code = truncate(failCode, 64, "GATEWAY_ERROR");
        String reason = truncate(failReason, 255, "退款执行失败");
        LocalDateTime now = LocalDateTime.now(clock);
        int updated = refundMapper.markFailed(refundNo, code, reason, wxRefundId, now);
        if (updated > 0) {
            Refund refund = refundMapper.findByRefundNo(refundNo);
            alertService.refundFailed(refundNo, refund == null ? null : refund.getOrderNo(), code, reason);
        }
    }

    @Transactional
    public void incrementRetry(String refundNo) {
        refundMapper.incrementRetry(refundNo, LocalDateTime.now(clock));
    }

    private String truncate(String value, int maxLength, String defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        String stripped = value.strip();
        return stripped.length() > maxLength ? stripped.substring(0, maxLength) : stripped;
    }

    private BusinessException stateConflict(String message) {
        return BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", message);
    }
}
