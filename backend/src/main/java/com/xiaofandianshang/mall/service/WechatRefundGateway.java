package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaofandianshang.mall.config.WxPayProperties;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 微信支付 APIv3 退款申请 / 查询实现。
 * 任何失败都返回 FAILED 结果（含 fail_code/fail_reason），不向上抛出 5xx。
 */
@Component
@RequiredArgsConstructor
public class WechatRefundGateway implements RefundGateway {

    private static final Logger log = LoggerFactory.getLogger(WechatRefundGateway.class);
    private static final String AUTH_SCHEMA = "WECHATPAY2-SHA256-RSA2048";
    private static final int REASON_MAX_LENGTH = 80;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WxPayProperties properties;
    private final WechatPayHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Override
    public RefundResult refund(RefundCommand command) {
        if (command == null || isBlank(command.refundNo()) || isBlank(command.orderNo())) {
            return RefundResult.failed("INVALID_REQUEST", "退款请求参数不完整", null);
        }
        WxPayProperties.Wxpay cfg = properties.getWxpay();
        try {
            ensureConfigured(cfg);
        } catch (BusinessException ex) {
            return RefundResult.failed("PAY_NOT_CONFIGURED", "微信退款未配置", null);
        }
        try {
            ObjectNode bodyNode = objectMapper.createObjectNode();
            bodyNode.put("out_trade_no", command.orderNo());
            bodyNode.put("out_refund_no", command.refundNo());
            String reason = command.reason() == null ? "" : command.reason().strip();
            if (reason.length() > REASON_MAX_LENGTH) {
                reason = reason.substring(0, REASON_MAX_LENGTH);
            }
            if (!reason.isEmpty()) {
                bodyNode.put("reason", reason);
            }
            bodyNode.put("notify_url", properties.getRefundNotifyUrl());
            ObjectNode amount = bodyNode.putObject("amount");
            amount.put("refund", command.refundAmountCents());
            amount.put("total", command.totalAmountCents());
            amount.put("currency", "CNY");
            String body = objectMapper.writeValueAsString(bodyNode);
            String url = cfg.getRefundUrl();
            String authorization = authorize(cfg, "POST", url, body);
            WechatPayHttpClient.HttpResult result = httpClient.post(url, authorization, body);
            if (result == null) {
                return RefundResult.failed("GATEWAY_ERROR", "微信退款网关无响应", null);
            }
            if (result.status() < 200 || result.status() >= 300) {
                log.warn("微信退款申请失败 refundNo={} httpStatus={}", command.refundNo(), result.status());
                return RefundResult.failed("HTTP_" + result.status(),
                        "微信退款接口返回状态 " + result.status(), null);
            }
            return parseResult(result.body());
        } catch (BusinessException ex) {
            return RefundResult.failed(ex.getCode(), "微信退款未配置", null);
        } catch (Exception ex) {
            log.warn("微信退款申请异常 refundNo={} error={}", command.refundNo(), ex.getClass().getSimpleName());
            return RefundResult.failed("GATEWAY_ERROR", "微信退款调用异常", null);
        }
    }

    @Override
    public RefundResult query(String refundNo) {
        if (isBlank(refundNo)) {
            return RefundResult.failed("INVALID_REQUEST", "退款单号不能为空", null);
        }
        WxPayProperties.Wxpay cfg = properties.getWxpay();
        try {
            ensureConfigured(cfg);
        } catch (BusinessException ex) {
            return RefundResult.failed("PAY_NOT_CONFIGURED", "微信退款未配置", null);
        }
        try {
            String template = cfg.getRefundQueryUrl();
            String url = template.contains("{refundNo}")
                    ? template.replace("{refundNo}", refundNo)
                    : template.endsWith("/") ? template + refundNo : template + "/" + refundNo;
            String authorization = authorize(cfg, "GET", url, "");
            WechatPayHttpClient.HttpResult result = httpClient.get(url, authorization);
            if (result == null) {
                return RefundResult.failed("GATEWAY_ERROR", "微信退款网关无响应", null);
            }
            if (result.status() < 200 || result.status() >= 300) {
                return RefundResult.failed("HTTP_" + result.status(),
                        "微信退款查询接口返回状态 " + result.status(), null);
            }
            return parseResult(result.body());
        } catch (BusinessException ex) {
            return RefundResult.failed(ex.getCode(), "微信退款未配置", null);
        } catch (RuntimeException ex) {
            log.warn("微信退款查询异常 refundNo={} error={}", refundNo, ex.getClass().getSimpleName());
            return RefundResult.failed("GATEWAY_ERROR", "微信退款查询异常", null);
        }
    }

    private RefundResult parseResult(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.isObject()) {
                return RefundResult.failed("INVALID_RESPONSE", "微信退款响应格式非法", null);
            }
            String wxRefundId = root.path("refund_id").asText(null);
            String status = root.path("status").asText("");
            return switch (status) {
                case "SUCCESS" -> RefundResult.success(wxRefundId);
                case "PROCESSING" -> RefundResult.processing(wxRefundId);
                case "ABNORMAL", "CLOSED" -> RefundResult.failed(status, "微信退款状态为 " + status, wxRefundId);
                default -> RefundResult.failed(status.isBlank() ? "INVALID_RESPONSE" : status,
                        "微信退款返回状态 " + (status.isBlank() ? "未知" : status), wxRefundId);
            };
        } catch (IOException ex) {
            return RefundResult.failed("INVALID_RESPONSE", "微信退款响应解析失败", null);
        }
    }

    private void ensureConfigured(WxPayProperties.Wxpay cfg) {
        if (cfg == null
                || isBlank(cfg.getAppid())
                || isBlank(cfg.getMchid())
                || isBlank(cfg.getApiV3Key())
                || isBlank(cfg.getCertSerial())
                || isBlank(cfg.getPrivateKeyPath())
                || isBlank(cfg.getRefundUrl())
                || isBlank(cfg.getRefundQueryUrl())
                || isBlank(properties.getRefundNotifyUrl())) {
            throw BusinessException.of(HttpStatus.SERVICE_UNAVAILABLE, "PAY_NOT_CONFIGURED", "微信支付未配置");
        }
    }

    private String authorize(WxPayProperties.Wxpay cfg, String method, String url, String body) {
        URI uri = URI.create(url);
        String path = uri.getRawPath();
        if (uri.getRawQuery() != null && !uri.getRawQuery().isBlank()) {
            path = path + "?" + uri.getRawQuery();
        }
        PrivateKey privateKey = loadPrivateKey(cfg.getPrivateKeyPath());
        String timestamp = String.valueOf(LocalDateTime.now(clock).atZone(clock.getZone()).toEpochSecond());
        String nonce = randomNonce();
        String message = method + "\n" + path + "\n" + timestamp + "\n" + nonce + "\n"
                + (body == null ? "" : body) + "\n";
        String signature = sign(privateKey, message);
        return AUTH_SCHEMA + " mchid=\"" + cfg.getMchid() + "\",nonce_str=\"" + nonce
                + "\",signature=\"" + signature + "\",timestamp=\"" + timestamp + "\",serial_no=\""
                + cfg.getCertSerial() + "\"";
    }

    private PrivateKey loadPrivateKey(String path) {
        try {
            String pem = Files.readString(Path.of(path), StandardCharsets.UTF_8);
            String base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(base64);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (Exception ex) {
            log.warn("微信支付商户私钥加载失败 error={}", ex.getClass().getSimpleName());
            throw BusinessException.of(HttpStatus.SERVICE_UNAVAILABLE, "PAY_NOT_CONFIGURED", "微信支付未配置");
        }
    }

    private String sign(PrivateKey privateKey, String message) {
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey);
            signature.update(message.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("微信支付签名构造失败", ex);
        }
    }

    private String randomNonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
