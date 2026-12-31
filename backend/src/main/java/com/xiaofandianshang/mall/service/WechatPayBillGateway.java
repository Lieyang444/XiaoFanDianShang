package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * 微信支付 APIv3 交易账单申请 + 下载 + 哈希校验 + CSV 解析。
 */
@Component
@RequiredArgsConstructor
public class WechatPayBillGateway implements PayBillGateway {

    private static final Logger log = LoggerFactory.getLogger(WechatPayBillGateway.class);
    private static final String AUTH_SCHEMA = "WECHATPAY2-SHA256-RSA2048";
    private static final int MAX_BILL_FILE_BYTES = 10 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WxPayProperties properties;
    private final WechatPayHttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Override
    public List<TradeBillRow> fetchTradeBill(LocalDate bizDate) {
        if (bizDate == null) {
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "RECON_BILL_FETCH_FAILED", "微信账单获取失败");
        }
        WxPayProperties.Wxpay cfg = properties.getWxpay();
        try {
            ensureConfigured(cfg);
            String billUrl = cfg.getBillUrl();
            String url = billUrl + (billUrl.contains("?") ? "&" : "?")
                    + "bill_date=" + bizDate + "&bill_type=ALL";
            String authorization = authorize(cfg, "GET", url, "");
            WechatPayHttpClient.HttpResult result = httpClient.get(url, authorization);
            if (result == null || result.status() < 200 || result.status() >= 300) {
                log.warn("微信账单申请失败 bizDate={} status={}", bizDate,
                        result == null ? "null" : result.status());
                throw new IllegalStateException("账单申请失败");
            }
            JsonNode root = objectMapper.readTree(result.body());
            String hashType = root.path("hash_type").asText("");
            String hashValue = root.path("hash_value").asText("");
            String downloadUrl = root.path("download_url").asText("");
            if (hashType.isBlank() || hashValue.isBlank() || downloadUrl.isBlank()) {
                log.warn("微信账单申请响应缺少字段 bizDate={}", bizDate);
                throw new IllegalStateException("账单响应缺少字段");
            }
            WechatPayHttpClient.DownloadResult download = httpClient.download(downloadUrl, null);
            if (download == null || download.status() < 200 || download.status() >= 300
                    || download.body() == null) {
                log.warn("微信账单下载失败 bizDate={} status={}", bizDate,
                        download == null ? "null" : download.status());
                throw new IllegalStateException("账单下载失败");
            }
            if (download.body().length > MAX_BILL_FILE_BYTES) {
                log.warn("微信账单文件过大 bizDate={} bytes={}", bizDate, download.body().length);
                throw new IllegalStateException("账单文件过大");
            }
            verifyHash(hashType, hashValue, download.body());
            String content = new String(download.body(), StandardCharsets.UTF_8);
            return PaymentBillCsvParser.parse(content);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("微信账单获取失败 bizDate={} error={}", bizDate, ex.getClass().getSimpleName());
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "RECON_BILL_FETCH_FAILED", "微信账单获取失败");
        }
    }

    private void verifyHash(String hashType, String expected, byte[] content) {
        String algorithm = switch (hashType.trim().toUpperCase()) {
            case "SHA1" -> "SHA-1";
            case "SHA256" -> "SHA-256";
            default -> throw new IllegalStateException("不支持的账单哈希算法");
        };
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            String actual = HexFormat.of().formatHex(digest.digest(content));
            if (!actual.equalsIgnoreCase(expected.trim())) {
                throw new IllegalStateException("账单哈希校验失败");
            }
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("账单哈希校验失败");
        }
    }

    private void ensureConfigured(WxPayProperties.Wxpay cfg) {
        if (cfg == null
                || isBlank(cfg.getMchid())
                || isBlank(cfg.getApiV3Key())
                || isBlank(cfg.getCertSerial())
                || isBlank(cfg.getPrivateKeyPath())
                || isBlank(cfg.getBillUrl())) {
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
