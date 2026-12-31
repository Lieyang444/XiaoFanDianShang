package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.config.WxPayProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WechatRefundGatewayTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));

    @TempDir
    Path tempDir;

    private WechatPayHttpClient httpClient;
    private WxPayProperties properties;
    private WechatRefundGateway gateway;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        byte[] pkcs8 = generator.generateKeyPair().getPrivate().getEncoded();
        Path keyFile = tempDir.resolve("merchant_key.pem");
        Files.writeString(keyFile, "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getEncoder().encodeToString(pkcs8)
                + "\n-----END PRIVATE KEY-----\n", StandardCharsets.UTF_8);
        properties = new WxPayProperties();
        properties.setMock(false);
        properties.setRefundNotifyUrl("https://example.com/api/refunds/wechat/notify");
        WxPayProperties.Wxpay wxpay = properties.getWxpay();
        wxpay.setAppid("wx-app");
        wxpay.setMchid("mch-1");
        wxpay.setApiV3Key("0123456789abcdef0123456789abcdef");
        wxpay.setCertSerial("MERCHANT-SERIAL");
        wxpay.setPrivateKeyPath(keyFile.toString());
        httpClient = mock(WechatPayHttpClient.class);
        gateway = new WechatRefundGateway(properties, httpClient, objectMapper, clock);
    }

    private RefundGateway.RefundCommand command() {
        return new RefundGateway.RefundCommand("REF1", "ORD1", 100L, 200L, "不想要了", 9L);
    }

    @Test
    void refundPostsSignedRequestAndMapsSuccessAndProcessing() throws Exception {
        when(httpClient.post(eq("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds"), anyString(), anyString()))
                .thenReturn(new WechatPayHttpClient.HttpResult(200,
                        "{\"refund_id\":\"WX-R1\",\"status\":\"SUCCESS\"}"));

        var result = gateway.refund(command());

        assertTrue(result.isSuccess());
        assertEquals("SUCCESS", result.state());
        assertEquals("WX-R1", result.wxRefundId());
        ArgumentCaptor<String> auth = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(httpClient).post(anyString(), auth.capture(), body.capture());
        assertTrue(auth.getValue().startsWith("WECHATPAY2-SHA256-RSA2048 "));
        assertTrue(auth.getValue().contains("mchid=\"mch-1\""));
        assertTrue(auth.getValue().contains("serial_no=\"MERCHANT-SERIAL\""));
        JsonNode json = objectMapper.readTree(body.getValue());
        assertEquals("ORD1", json.path("out_trade_no").asText());
        assertEquals("REF1", json.path("out_refund_no").asText());
        assertEquals("https://example.com/api/refunds/wechat/notify", json.path("notify_url").asText());
        assertEquals(100L, json.path("amount").path("refund").asLong());
        assertEquals(200L, json.path("amount").path("total").asLong());
        assertEquals("CNY", json.path("amount").path("currency").asText());

        when(httpClient.post(anyString(), anyString(), anyString()))
                .thenReturn(new WechatPayHttpClient.HttpResult(200,
                        "{\"refund_id\":\"WX-R2\",\"status\":\"PROCESSING\"}"));
        assertTrue(gateway.refund(command()).isProcessing());
    }

    @Test
    void refundHttpFailureAndAbnormalStatusReturnFailedWithoutThrowing() {
        when(httpClient.post(anyString(), anyString(), anyString()))
                .thenReturn(new WechatPayHttpClient.HttpResult(500, "{}"));
        var httpFail = gateway.refund(command());
        assertFalse(httpFail.isSuccess());
        assertEquals("HTTP_500", httpFail.failCode());

        when(httpClient.post(anyString(), anyString(), anyString()))
                .thenReturn(new WechatPayHttpClient.HttpResult(200, "{\"status\":\"CLOSED\",\"refund_id\":\"WX-R3\"}"));
        var closed = gateway.refund(command());
        assertEquals("FAILED", closed.state());
        assertEquals("CLOSED", closed.failCode());

        when(httpClient.post(anyString(), anyString(), anyString()))
                .thenReturn(new WechatPayHttpClient.HttpResult(200, "not-json"));
        assertEquals("INVALID_RESPONSE", gateway.refund(command()).failCode());

        httpClient = mock(WechatPayHttpClient.class);
        gateway = new WechatRefundGateway(properties, httpClient, objectMapper, clock);
        when(httpClient.post(anyString(), anyString(), anyString())).thenThrow(new RuntimeException("io"));
        var error = gateway.refund(command());
        assertEquals("GATEWAY_ERROR", error.failCode());
    }

    @Test
    void missingConfigurationReturnsPayNotConfiguredWithoutHttpCalls() {
        properties.setRefundNotifyUrl("");
        var result = gateway.refund(command());
        assertEquals("FAILED", result.state());
        assertEquals("PAY_NOT_CONFIGURED", result.failCode());
        assertEquals("PAY_NOT_CONFIGURED", gateway.query("REF1").failCode());
        verify(httpClient, never()).post(anyString(), anyString(), anyString());
        verify(httpClient, never()).get(anyString(), anyString());
    }

    @Test
    void refundInvalidCommandIsRejected() {
        assertEquals("INVALID_REQUEST", gateway.refund(null).failCode());
        assertEquals("INVALID_REQUEST", gateway.refund(new RefundGateway.RefundCommand("", "ORD1", 1L, 1L, null, 1L)).failCode());
        assertEquals("INVALID_REQUEST", gateway.query(" ").failCode());
    }

    @Test
    void queryReplacesRefundNoAndMapsResult() {
        when(httpClient.get(eq("https://api.mch.weixin.qq.com/v3/refund/domestic/refunds/REF1"), anyString()))
                .thenReturn(new WechatPayHttpClient.HttpResult(200,
                        "{\"refund_id\":\"WX-R1\",\"status\":\"SUCCESS\"}"));

        var result = gateway.query("REF1");

        assertTrue(result.isSuccess());
        assertEquals("WX-R1", result.wxRefundId());
        ArgumentCaptor<String> auth = ArgumentCaptor.forClass(String.class);
        verify(httpClient).get(anyString(), auth.capture());
        assertNotNull(auth.getValue());
        assertTrue(auth.getValue().contains("WECHATPAY2-SHA256-RSA2048 "));
    }
}
