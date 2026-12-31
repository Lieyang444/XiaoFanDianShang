package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.WxPayProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * dev/测试环境 mock 退款网关：不访问网络，默认同步成功（refund_id 以 MOCK- 开头）。
 * app.pay.mock-refund-failure=true 时返回失败，用于验收失败与人工重试。
 */
@Component
@RequiredArgsConstructor
public class MockRefundGateway implements RefundGateway {

    private final WxPayProperties properties;

    @Override
    public RefundResult refund(RefundCommand command) {
        if (properties.isMockRefundFailure()) {
            return RefundResult.failed("MOCK_REFUND_FAILED", "模拟退款失败", null);
        }
        return RefundResult.success("MOCK-" + command.refundNo());
    }

    @Override
    public RefundResult query(String refundNo) {
        if (properties.isMockRefundFailure()) {
            return RefundResult.failed("MOCK_REFUND_FAILED", "模拟退款失败", null);
        }
        return RefundResult.success("MOCK-" + refundNo);
    }
}
