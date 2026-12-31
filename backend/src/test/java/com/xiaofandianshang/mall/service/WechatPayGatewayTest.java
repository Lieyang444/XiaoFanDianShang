package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.config.WxPayProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WechatPayGatewayTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));

    private KeyPair rsaKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private WxPayProperties configured(Path keyFile) throws Exception {
        WxPayProperties props = new WxPayProperties();
        props.setMock(false);
        props.setNotifyUrl("https://example.com/api/payments/wechat/notify");
        WxPayProperties.Wxpay wxpay = props.getWxpay();
        wxpay.setAppid("wx-app");
        wxpay.setMchid("mch-1");
        wxpay.setApiV3Key("0123456789abcdef0123456789abcdef");
        wxpay.setCertSerial("MERCHANT-SERIAL");
        wxpay.setPrivateKeyPath(keyFile.toString());
        wxpay.setPlatformCertPath("unused");
        wxpay.setPlatformSerial("PLATFORM-SERIAL");
        wxpay.setJsapiUrl("https://api.mch.weixin.qq.com/v3/pay/transactions/jsapi");
        return props;
    }

    private Path writePrivateKey(KeyPair keyPair, Path dir) throws Exception {
        Path keyFile = dir.resolve("apiclient_key.pem");
        String base64 = Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded());
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\n" + base64 + "\n-----END PRIVATE KEY-----\n",
                StandardCharsets.UTF_8);
        return keyFile;
    }

    private boolean verify(KeyPair keyPair, String message, String signatureBase64) throws Exception {
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(keyPair.getPublic());
        verifier.update(message.getBytes(StandardCharsets.UTF_8));
        return verifier.verify(Base64.getDecoder().decode(signatureBase64));
    }

    private String authValue(String authorization, String name) {
        Matcher matcher = Pattern.compile(name + "=\"([^\"]*)\"").matcher(authorization);
        assertTrue(matcher.find(), "缺少授权字段 " + name);
        return matcher.group(1);
    }

    @Test
    void prepayBuildsSignedApiV3RequestAndVerifiesPaySign(@TempDir Path dir) throws Exception {
        KeyPair keyPair = rsaKeyPair();
        Path keyFile = writePrivateKey(keyPair, dir);
        WxPayProperties props = configured(keyFile);
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();
        WechatPayHttpClient httpClient = (url, authorization, body) -> {
            capturedAuth.set(authorization);
            capturedBody.set(body);
            return new WechatPayHttpClient.HttpResult(200, "{\"prepay_id\":\"wx_prepay_123\"}");
        };
        WechatPayGateway gateway = new WechatPayGateway(props, httpClient, objectMapper, clock);

        var payParams = gateway.prepay(new PayPrepayCommand("ORD1", 15800L, "机械键盘", "openid-1", "wx-app"));

        JsonNode body = objectMapper.readTree(capturedBody.get());
        assertEquals("wx-app", body.path("appid").asText());
        assertEquals("mch-1", body.path("mchid").asText());
        assertEquals("机械键盘", body.path("description").asText());
        assertEquals("ORD1", body.path("out_trade_no").asText());
        assertEquals("https://example.com/api/payments/wechat/notify", body.path("notify_url").asText());
        assertEquals(15800L, body.path("amount").path("total").asLong());
        assertEquals("CNY", body.path("amount").path("currency").asText());
        assertEquals("openid-1", body.path("payer").path("openid").asText());

        String auth = capturedAuth.get();
        assertTrue(auth.startsWith("WECHATPAY2-SHA256-RSA2048 "));
        assertEquals("mch-1", authValue(auth, "mchid"));
        assertEquals("MERCHANT-SERIAL", authValue(auth, "serial_no"));
        String message = "POST\n/v3/pay/transactions/jsapi\n" + authValue(auth, "timestamp") + "\n"
                + authValue(auth, "nonce_str") + "\n" + capturedBody.get() + "\n";
        assertTrue(verify(keyPair, message, authValue(auth, "signature")));

        assertEquals("wx-app", payParams.appId());
        assertEquals("prepay_id=wx_prepay_123", payParams.packageValue());
        assertEquals("RSA", payParams.signType());
        String payMessage = payParams.appId() + "\n" + payParams.timeStamp() + "\n"
                + payParams.nonceStr() + "\n" + payParams.packageValue() + "\n";
        assertTrue(verify(keyPair, payMessage, payParams.paySign()));
    }

    @Test
    void missingConfigurationReturns503PayNotConfigured(@TempDir Path dir) {
        WxPayProperties props = new WxPayProperties();
        props.setMock(false);
        WechatPayGateway gateway = new WechatPayGateway(props, (url, auth, body) -> {
            throw new AssertionError("不应发起 HTTP 请求");
        }, objectMapper, clock);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> gateway.prepay(new PayPrepayCommand("ORD1", 100L, "商品", "openid-1", null)));

        assertEquals(503, ex.getStatus().value());
        assertEquals("PAY_NOT_CONFIGURED", ex.getCode());
    }

    @Test
    void gatewayErrorResponseReturns502(@TempDir Path dir) throws Exception {
        KeyPair keyPair = rsaKeyPair();
        Path keyFile = writePrivateKey(keyPair, dir);
        WxPayProperties props = configured(keyFile);
        WechatPayGateway gateway = new WechatPayGateway(props,
                (url, auth, body) -> new WechatPayHttpClient.HttpResult(500, "{\"code\":\"SYSTEM_ERROR\"}"),
                objectMapper, clock);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> gateway.prepay(new PayPrepayCommand("ORD1", 15800L, "机械键盘", "openid-1", "wx-app")));

        assertEquals(502, ex.getStatus().value());
        assertEquals("PAY_GATEWAY_ERROR", ex.getCode());
    }

    @Test
    void missingPrepayIdReturns502(@TempDir Path dir) throws Exception {
        KeyPair keyPair = rsaKeyPair();
        Path keyFile = writePrivateKey(keyPair, dir);
        WxPayProperties props = configured(keyFile);
        WechatPayGateway gateway = new WechatPayGateway(props,
                (url, auth, body) -> new WechatPayHttpClient.HttpResult(200, "{}"),
                objectMapper, clock);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> gateway.prepay(new PayPrepayCommand("ORD1", 15800L, "机械键盘", "openid-1", "wx-app")));

        assertEquals(502, ex.getStatus().value());
        assertEquals("PAY_GATEWAY_ERROR", ex.getCode());
    }
}
