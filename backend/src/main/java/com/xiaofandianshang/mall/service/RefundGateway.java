package com.xiaofandianshang.mall.service;

/**
 * 退款网关抽象：申请退款与查询退款状态。
 */
public interface RefundGateway {

    /**
     * 请求退款（out_refund_no 幂等）。
     */
    RefundResult refund(RefundCommand command);

    /**
     * 查询退款状态。
     */
    RefundResult query(String refundNo);

    record RefundCommand(
            String refundNo,
            String orderNo,
            long refundAmountCents,
            long totalAmountCents,
            String reason,
            Long operatorId
    ) {
    }

    /**
     * 网关调用结果：state 为 SUCCESS / PROCESSING / FAILED。
     */
    record RefundResult(String state, String wxRefundId, String failCode, String failReason) {

        public static RefundResult success(String wxRefundId) {
            return new RefundResult("SUCCESS", wxRefundId, null, null);
        }

        public static RefundResult processing(String wxRefundId) {
            return new RefundResult("PROCESSING", wxRefundId, null, null);
        }

        public static RefundResult failed(String failCode, String failReason, String wxRefundId) {
            return new RefundResult("FAILED", wxRefundId, failCode, failReason);
        }

        public boolean isSuccess() {
            return "SUCCESS".equals(state);
        }

        public boolean isProcessing() {
            return "PROCESSING".equals(state);
        }
    }
}
