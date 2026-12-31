package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.dto.PayParamsResponse;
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
 * 微信支付 APIv3 JSAPI 下单与小程序调起支付参数签名实现。
 * 凭证仅从配置（环境变量/文件路径）读取，不进入日志或响应。
 */
@Component
@RequiredArgsConstructor
public class WechatPayGateway implements PayGateway {

    private static final Logger log = LoggerFactory.getLogger(WechatPayGateway.class);
    private static final String AUTH_SCHEMA = "WECHATPAY2-SHA256-RSA2048";
    private static final String SIGN_TYPE = "RSA";
    private static final int DESCRIPTION_MAX_LENGTH = 127;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WxPayProperties properties;
    private final WechatPayHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Override
    public PayParamsResponse prepay(PayPrepayCommand command) {
        WxPayProperties.Wxpay cfg = properties.getWxpay();
        ensureConfigured(cfg);
        if (command == null || command.orderNo() == null || command.amountCents() == null) {
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "PAY_GATEWAY_ERROR", "微信支付下单失败");
        }
        if (command.openid() == null || command.openid().isBlank()) {
            log.warn("微信支付下单失败：买家缺少 openid orderNo={}", command.orderNo());
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "PAY_GATEWAY_ERROR", "微信支付下单失败");
        }
        String description = command.description() == null ? "" : command.description().strip();
        if (description.isEmpty()) {
            description = "订单支付";
        }
        if (description.length() > DESCRIPTION_MAX_LENGTH) {
            description = description.substring(0, DESCRIPTION_MAX_LENGTH);
        }
        ObjectNode bodyNode = objectMapper.createObjectNode();
        bodyNode.put("appid", cfg.getAppid());
        bodyNode.put("mchid", cfg.getMchid());
        bodyNode.put("description", description);
        bodyNode.put("out_trade_no", command.orderNo());
        bodyNode.put("notify_url", properties.getNotifyUrl());
        ObjectNode amount = bodyNode.putObject("amount");
        amount.put("total", command.amountCents());
        amount.put("currency", "CNY");
        ObjectNode payer = bodyNode.putObject("payer");
        payer.put("openid", command.openid());
        String body;
        try {
            body = objectMapper.writeValueAsString(bodyNode);
        } catch (IOException ex) {
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "PAY_GATEWAY_ERROR", "微信支付下单失败");
        }

        String url = cfg.getJsapiUrl();
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException ex) {
            throw BusinessException.of(HttpStatus.SERVICE_UNAVAILABLE, "PAY_NOT_CONFIGURED", "微信支付未配置");
        }
        String path = uri.getRawPath();
        if (uri.getRawQuery() != null && !uri.getRawQuery().isBlank()) {
            path = path + "?" + uri.getRawQuery();
        }
        PrivateKey privateKey = loadPrivateKey(cfg.getPrivateKeyPath());
        String timestamp = String.valueOf(LocalDateTime.now(clock).atZone(clock.getZone()).toEpochSecond());
        String nonce = randomNonce();
        String message = "POST\n" + path + "\n" + timestamp + "\n" + nonce + "\n" + body + "\n";
        String signature = sign(privateKey, message);
        String authorization = AUTH_SCHEMA + " mchid=\"" + cfg.getMchid() + "\",nonce_str=\"" + nonce
                + "\",signature=\"" + signature + "\",timestamp=\"" + timestamp + "\",serial_no=\""
                + cfg.getCertSerial() + "\"";

        WechatPayHttpClient.HttpResult result;
        try {
            result = httpClient.post(url, authorization, body);
        } catch (RuntimeException ex) {
            log.warn("微信支付下单网络异常 orderNo={} error={}", command.orderNo(), ex.getClass().getSimpleName());
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "PAY_GATEWAY_ERROR", "微信支付下单失败");
        }
        if (result == null || result.status() < 200 || result.status() >= 300) {
            log.warn("微信支付下单失败 orderNo={} status={}", command.orderNo(), result == null ? "null" : result.status());
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "PAY_GATEWAY_ERROR", "微信支付下单失败");
        }
        String prepayId;
        try {
            JsonNode root = objectMapper.readTree(result.body());
            prepayId = root == null ? null : root.path("prepay_id").asText(null);
        } catch (IOException ex) {
            prepayId = null;
        }
        if (prepayId == null || prepayId.isBlank()) {
            log.warn("微信支付下单响应缺少 prepay_id orderNo={}", command.orderNo());
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "PAY_GATEWAY_ERROR", "微信支付下单失败");
        }
        String packageValue = "prepay_id=" + prepayId;
        String payTimeStamp = String.valueOf(LocalDateTime.now(clock).atZone(clock.getZone()).toEpochSecond());
        String payNonce = randomNonce();
        String paySign = sign(privateKey, cfg.getAppid() + "\n" + payTimeStamp + "\n" + payNonce + "\n"
                + packageValue + "\n");
        return new PayParamsResponse(cfg.getAppid(), payTimeStamp, payNonce, packageValue, SIGN_TYPE, paySign);
    }

    private void ensureConfigured(WxPayProperties.Wxpay cfg) {
        if (cfg == null
                || isBlank(cfg.getAppid())
                || isBlank(cfg.getMchid())
                || isBlank(cfg.getApiV3Key())
                || isBlank(cfg.getCertSerial())
                || isBlank(cfg.getPrivateKeyPath())
                || isBlank(cfg.getPlatformCertPath())
                || isBlank(cfg.getPlatformSerial())
                || isBlank(properties.getNotifyUrl())
                || isBlank(cfg.getJsapiUrl())) {
            throw BusinessException.of(HttpStatus.SERVICE_UNAVAILABLE, "PAY_NOT_CONFIGURED", "微信支付未配置");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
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
            log.warn("微信支付签名构造失败 error={}", ex.getClass().getSimpleName());
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "PAY_GATEWAY_ERROR", "微信支付下单失败");
        }
    }

    private String randomNonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
