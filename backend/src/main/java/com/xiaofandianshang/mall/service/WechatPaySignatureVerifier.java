package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.WxPayProperties;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;

/**
 * 微信支付回调验签：校验时间戳窗口（±5 分钟）、平台证书序列号与 SHA256withRSA 签名。
 */
@Component
@RequiredArgsConstructor
public class WechatPaySignatureVerifier {

    private static final Logger log = LoggerFactory.getLogger(WechatPaySignatureVerifier.class);
    private static final long MAX_TIMESTAMP_SKEW_SECONDS = 300L;

    private final WxPayProperties properties;
    private final Clock clock;

    private volatile String cachedCertPath;
    private volatile PublicKey cachedPublicKey;

    public boolean verify(String timestamp, String nonce, String signatureBase64, String serial, String body) {
        if (isBlank(timestamp) || isBlank(nonce) || isBlank(signatureBase64) || isBlank(serial) || body == null) {
            return false;
        }
        WxPayProperties.Wxpay cfg = properties.getWxpay();
        if (cfg == null || isBlank(cfg.getPlatformSerial()) || isBlank(cfg.getPlatformCertPath())) {
            log.warn("微信支付回调验签失败：平台证书未配置");
            return false;
        }
        if (!cfg.getPlatformSerial().equals(serial)) {
            log.warn("微信支付回调验签失败：平台证书序列号不匹配");
            return false;
        }
        long requestTimestamp;
        try {
            requestTimestamp = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException ex) {
            log.warn("微信支付回调验签失败：时间戳格式不正确");
            return false;
        }
        long nowSeconds = LocalDateTime.now(clock).atZone(clock.getZone()).toEpochSecond();
        if (Math.abs(nowSeconds - requestTimestamp) > MAX_TIMESTAMP_SKEW_SECONDS) {
            log.warn("微信支付回调验签失败：时间戳超出允许窗口");
            return false;
        }
        try {
            PublicKey publicKey = loadPublicKey(cfg.getPlatformCertPath());
            if (publicKey == null) {
                return false;
            }
            String message = timestamp + "\n" + nonce + "\n" + body + "\n";
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(publicKey);
            verifier.update(message.getBytes(StandardCharsets.UTF_8));
            boolean valid = verifier.verify(Base64.getDecoder().decode(signatureBase64));
            if (!valid) {
                log.warn("微信支付回调验签失败：签名不匹配");
            }
            return valid;
        } catch (Exception ex) {
            log.warn("微信支付回调验签失败 error={}", ex.getClass().getSimpleName());
            return false;
        }
    }

    private PublicKey loadPublicKey(String certPath) {
        PublicKey current = cachedPublicKey;
        if (current != null && certPath.equals(cachedCertPath)) {
            return current;
        }
        try {
            byte[] content = Files.readAllBytes(Path.of(certPath));
            String text = new String(content, StandardCharsets.UTF_8);
            PublicKey key;
            if (text.contains("-----BEGIN PUBLIC KEY-----")) {
                String base64 = text.replace("-----BEGIN PUBLIC KEY-----", "")
                        .replace("-----END PUBLIC KEY-----", "")
                        .replaceAll("\\s", "");
                key = java.security.KeyFactory.getInstance("RSA")
                        .generatePublic(new java.security.spec.X509EncodedKeySpec(Base64.getDecoder().decode(base64)));
            } else {
                try (InputStream in = Files.newInputStream(Path.of(certPath))) {
                    CertificateFactory factory = CertificateFactory.getInstance("X.509");
                    X509Certificate certificate = (X509Certificate) factory.generateCertificate(in);
                    key = certificate.getPublicKey();
                }
            }
            cachedCertPath = certPath;
            cachedPublicKey = key;
            return key;
        } catch (Exception ex) {
            log.warn("微信支付平台证书加载失败 error={}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
