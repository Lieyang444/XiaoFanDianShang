package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.dto.ConfirmPaymentCommand;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.repository.OrderMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * 微信支付 APIv3 回调处理：验签 → AES-256-GCM 解密 → 校验事件/商户/应用/金额 → 幂等入账。
 */
@Service
@RequiredArgsConstructor
public class WechatPayNotifyService {

    private static final Logger log = LoggerFactory.getLogger(WechatPayNotifyService.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final WechatPaySignatureVerifier signatureVerifier;
    private final WxPayProperties properties;
    private final OrderMapper orderMapper;
    private final PaymentConfirmationService paymentConfirmationService;
    private final ObjectMapper objectMapper;
    private final AlertService alertService;

    public record NotifyAck(int httpStatus, String code, String message) {

        public static NotifyAck success() {
            return new NotifyAck(200, "SUCCESS", "成功");
        }

        public static NotifyAck unauthorized(String message) {
            return new NotifyAck(401, "FAIL", message);
        }

        public static NotifyAck serverError() {
            return new NotifyAck(500, "FAIL", "系统繁忙");
        }
    }

    public NotifyAck handleNotify(String timestamp, String nonce, String signature, String serial, String body) {
        try {
            if (!signatureVerifier.verify(timestamp, nonce, signature, serial, body)) {
                alertService.paymentAbnormal("NOTIFY_SIGNATURE_INVALID", null, null, null);
                return NotifyAck.unauthorized("验签失败");
            }
            JsonNode root;
            try {
                root = objectMapper.readTree(body);
            } catch (Exception ex) {
                return NotifyAck.unauthorized("报文格式错误");
            }
            if (root == null || !root.isObject()) {
                return NotifyAck.unauthorized("报文格式错误");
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
                log.warn("微信支付回调解密失败 error={}", ex.getClass().getSimpleName());
                alertService.paymentAbnormal("NOTIFY_DECRYPT_FAILED", null, null, null);
                return NotifyAck.unauthorized("解密失败");
            }
            JsonNode transaction;
            try {
                transaction = objectMapper.readTree(plaintext);
            } catch (Exception ex) {
                return NotifyAck.unauthorized("报文格式错误");
            }
            if (!"TRANSACTION.SUCCESS".equals(eventType)
                    || !"SUCCESS".equals(transaction.path("trade_state").asText(""))) {
                return NotifyAck.success();
            }
            String mchid = transaction.path("mchid").asText("");
            String appid = transaction.path("appid").asText("");
            if (cfg == null || !mchid.equals(cfg.getMchid()) || !appid.equals(cfg.getAppid())) {
                log.error("PAYMENT_NOTIFY_MERCHANT_MISMATCH mchid={} appid={}", mchid, appid);
                alertService.paymentAbnormal("PAYMENT_NOTIFY_MERCHANT_MISMATCH", null, null, null);
                return NotifyAck.unauthorized("商户信息不匹配");
            }
            String orderNo = transaction.path("out_trade_no").asText("");
            String transactionId = transaction.path("transaction_id").asText("");
            if (orderNo.isBlank() || transactionId.isBlank()) {
                return NotifyAck.unauthorized("报文缺少必要字段");
            }
            Order order = orderMapper.findByOrderNo(orderNo);
            if (order == null) {
                log.error("PAYMENT_NOTIFY_ORDER_NOT_FOUND orderNo={} transactionId={}", orderNo, transactionId);
                return NotifyAck.success();
            }
            JsonNode amountNode = transaction.path("amount");
            Long total = amountNode.hasNonNull("total") ? amountNode.path("total").asLong() : null;
            String currency = amountNode.path("currency").asText("");
            if (total == null || !total.equals(order.getTotalAmountCents()) || !"CNY".equals(currency)) {
                log.error("PAYMENT_MISMATCH orderNo={} transactionId={} notifyAmount={} orderAmount={} currency={}",
                        orderNo, transactionId, total, order.getTotalAmountCents(), currency);
                paymentConfirmationService.recordAnomaly(orderNo, transactionId, total, body,
                        PaymentConfirmationService.REASON_PAYMENT_MISMATCH);
                return NotifyAck.success();
            }
            LocalDateTime paidAt = parsePaidAt(transaction.path("success_time").asText(null));
            paymentConfirmationService.confirm(
                    new ConfirmPaymentCommand(orderNo, transactionId, total, paidAt, body));
            return NotifyAck.success();
        } catch (Exception ex) {
            log.error("PAYMENT_NOTIFY_ERROR error={}", ex.getClass().getSimpleName());
            alertService.paymentAbnormal("NOTIFY_INTERNAL_ERROR", null, null, null);
            return NotifyAck.serverError();
        }
    }

    private LocalDateTime parsePaidAt(String successTime) {
        if (successTime == null || successTime.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(successTime).atZoneSameInstant(ZONE).toLocalDateTime();
        } catch (Exception ex) {
            return null;
        }
    }
}
