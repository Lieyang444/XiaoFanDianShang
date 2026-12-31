package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.Refund;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * 微信退款结果通知处理：验签 → AES-256-GCM 解密 → 校验商户/应用/订单/退款单/金额 → 幂等终结或记录失败。
 */
@Service
@RequiredArgsConstructor
public class WechatRefundNotifyService {

    private static final Logger log = LoggerFactory.getLogger(WechatRefundNotifyService.class);
    private static final Set<String> FAILED_STATUSES = Set.of("ABNORMAL", "CLOSED");
    private static final Set<String> FAILED_EVENTS = Set.of("REFUND.ABNORMAL", "REFUND.CLOSED");

    private final WechatPaySignatureVerifier signatureVerifier;
    private final WxPayProperties properties;
    private final RefundMapper refundMapper;
    private final OrderMapper orderMapper;
    private final RefundSettlementService refundSettlementService;
    private final RefundStateService refundStateService;
    private final AlertService alertService;
    private final ObjectMapper objectMapper;

    public WechatPayNotifyService.NotifyAck handleNotify(String timestamp, String nonce, String signature,
                                                         String serial, String body) {
        try {
            if (!signatureVerifier.verify(timestamp, nonce, signature, serial, body)) {
                return WechatPayNotifyService.NotifyAck.unauthorized("验签失败");
            }
            JsonNode root;
            try {
                root = objectMapper.readTree(body);
            } catch (Exception ex) {
                return WechatPayNotifyService.NotifyAck.unauthorized("报文格式错误");
            }
            if (root == null || !root.isObject()) {
                return WechatPayNotifyService.NotifyAck.unauthorized("报文格式错误");
            }
            String eventType = root.path("event_type").asText("");
            JsonNode resource = root.path("resource");
            String ciphertext = resource.path("ciphertext").asText(null);
            String resourceNonce = resource.path("nonce").asText(null);
            String associatedData = resource.path("associated_data").asText("");
            WxPayProperties.Wxpay cfg = properties.getWxpay();
            String apiV3Key = cfg == null ? null : cfg.getApiV3Key();
            String plaintext;
            try {
                plaintext = WechatPayCrypto.decryptResource(apiV3Key, resourceNonce, associatedData, ciphertext);
            } catch (Exception ex) {
                log.warn("微信退款回调解密失败 error={}", ex.getClass().getSimpleName());
                return WechatPayNotifyService.NotifyAck.unauthorized("解密失败");
            }
            JsonNode plain;
            try {
                plain = objectMapper.readTree(plaintext);
            } catch (Exception ex) {
                return WechatPayNotifyService.NotifyAck.unauthorized("报文格式错误");
            }
            if (plain == null || !plain.isObject()) {
                return WechatPayNotifyService.NotifyAck.unauthorized("报文格式错误");
            }
            String mchid = plain.path("mchid").asText("");
            String appid = plain.path("appid").asText("");
            if (cfg == null || !mchid.equals(cfg.getMchid()) || (cfg.getAppid() != null
                    && !appid.isBlank() && !appid.equals(cfg.getAppid()))) {
                log.error("REFUND_NOTIFY_MERCHANT_MISMATCH mchid={} appid={}", mchid, appid);
                return WechatPayNotifyService.NotifyAck.unauthorized("商户信息不匹配");
            }
            String refundNo = plain.path("out_refund_no").asText("");
            if (refundNo.isBlank()) {
                return WechatPayNotifyService.NotifyAck.unauthorized("报文缺少必要字段");
            }
            Refund refund = refundMapper.findByRefundNo(refundNo);
            if (refund == null) {
                log.error("REFUND_NOTIFY_REFUND_NOT_FOUND refundNo={}", refundNo);
                return WechatPayNotifyService.NotifyAck.success();
            }
            String orderNo = plain.path("out_trade_no").asText("");
            if (!orderNo.isBlank() && !orderNo.equals(refund.getOrderNo())) {
                log.error("REFUND_NOTIFY_ORDER_MISMATCH refundNo={} orderNo={} localOrderNo={}",
                        refundNo, orderNo, refund.getOrderNo());
                alertService.paymentAbnormal("REFUND_NOTIFY_ORDER_MISMATCH", refund.getOrderNo(),
                        refundNo, null);
                return WechatPayNotifyService.NotifyAck.success();
            }
            JsonNode amountNode = plain.path("amount");
            Long notifyRefundAmount = amountNode.hasNonNull("refund") ? amountNode.path("refund").asLong() : null;
            if (notifyRefundAmount == null || !notifyRefundAmount.equals(refund.getAmountCents())) {
                log.error("REFUND_NOTIFY_AMOUNT_MISMATCH refundNo={} notifyRefund={} localRefund={}",
                        refundNo, notifyRefundAmount, refund.getAmountCents());
                alertService.paymentAbnormal("REFUND_NOTIFY_AMOUNT_MISMATCH", refund.getOrderNo(),
                        refundNo, notifyRefundAmount);
                return WechatPayNotifyService.NotifyAck.success();
            }
            Long notifyTotalAmount = amountNode.hasNonNull("total") ? amountNode.path("total").asLong() : null;
            Order order = orderMapper.findByOrderNo(refund.getOrderNo());
            if (notifyTotalAmount != null && order != null
                    && !notifyTotalAmount.equals(order.getTotalAmountCents())) {
                log.error("REFUND_NOTIFY_TOTAL_MISMATCH refundNo={} notifyTotal={} localTotal={}",
                        refundNo, notifyTotalAmount, order.getTotalAmountCents());
                alertService.paymentAbnormal("REFUND_NOTIFY_TOTAL_MISMATCH", refund.getOrderNo(),
                        refundNo, notifyTotalAmount);
                return WechatPayNotifyService.NotifyAck.success();
            }
            String refundStatus = plain.path("refund_status").asText("");
            String wxRefundId = plain.path("refund_id").asText(null);
            boolean successEvent = "REFUND.SUCCESS".equals(eventType) || "SUCCESS".equals(refundStatus);
            boolean failedEvent = FAILED_EVENTS.contains(eventType) || FAILED_STATUSES.contains(refundStatus);
            if (successEvent) {
                refundSettlementService.markSuccess(refundNo, wxRefundId);
                return WechatPayNotifyService.NotifyAck.success();
            }
            if (failedEvent) {
                String code = refundStatus.isBlank() ? eventType.replace("REFUND.", "") : refundStatus;
                String reason = "微信退款状态为 " + code;
                if (RefundService.STATUS_REFUNDING.equals(refund.getStatus())
                        || RefundService.STATUS_FAILED.equals(refund.getStatus())) {
                    refundStateService.markFailed(refundNo, code, reason, wxRefundId);
                }
                return WechatPayNotifyService.NotifyAck.success();
            }
            return WechatPayNotifyService.NotifyAck.success();
        } catch (Exception ex) {
            log.error("REFUND_NOTIFY_ERROR error={}", ex.getClass().getSimpleName());
            return WechatPayNotifyService.NotifyAck.serverError();
        }
    }
}
