package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.Refund;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WechatRefundNotifyServiceTest {

    private static final String API_V3_KEY = "0123456789abcdef0123456789abcdef";
    private static final String RESOURCE_NONCE = "123456789012";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private WechatPaySignatureVerifier verifier;
    private WxPayProperties properties;
    private RefundMapper refundMapper;
    private OrderMapper orderMapper;
    private RefundSettlementService settlementService;
    private RefundStateService stateService;
    private AlertService alertService;
    private WechatRefundNotifyService service;

    @BeforeEach
    void setUp() {
        verifier = mock(WechatPaySignatureVerifier.class);
        properties = new WxPayProperties();
        properties.setMock(false);
        properties.getWxpay().setAppid("wx-app");
        properties.getWxpay().setMchid("mch-1");
        properties.getWxpay().setApiV3Key(API_V3_KEY);
        refundMapper = mock(RefundMapper.class);
        orderMapper = mock(OrderMapper.class);
        settlementService = mock(RefundSettlementService.class);
        stateService = mock(RefundStateService.class);
        alertService = mock(AlertService.class);
        service = new WechatRefundNotifyService(verifier, properties, refundMapper, orderMapper,
                settlementService, stateService, alertService, objectMapper);
        when(verifier.verify(anyString(), anyString(), any(), any(), anyString())).thenReturn(true);
    }

    private String encrypt(String plain) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,
                new SecretKeySpec(API_V3_KEY.getBytes(StandardCharsets.UTF_8), "AES"),
                new GCMParameterSpec(128, RESOURCE_NONCE.getBytes(StandardCharsets.UTF_8)));
        byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(encrypted);
    }

    private String body(String eventType, String plain) throws Exception {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("event_type", eventType);
        ObjectNode resource = root.putObject("resource");
        resource.put("ciphertext", encrypt(plain));
        resource.put("nonce", RESOURCE_NONCE);
        resource.put("associated_data", "");
        return objectMapper.writeValueAsString(root);
    }

    private String plain(String eventType, String refundStatus, String amountRefund, String amountTotal) {
        return "{\"mchid\":\"mch-1\",\"appid\":\"wx-app\",\"out_trade_no\":\"ORD1\",\"out_refund_no\":\"REF1\","
                + "\"refund_id\":\"WX-R1\",\"refund_status\":\"" + refundStatus + "\","
                + "\"amount\":{\"refund\":" + amountRefund + ",\"total\":" + amountTotal + ",\"payer_total\":"
                + amountTotal + "}}";
    }

    private Refund refund(String status) {
        return Refund.builder().id(1L).refundNo("REF1").orderId(10L).orderNo("ORD1").userId(1L)
                .amountCents(100L).status(status).createdAt(LocalDateTime.of(2026, 12, 31, 13, 0)).build();
    }

    private Order order() {
        return Order.builder().id(10L).orderNo("ORD1").userId(1L).totalAmountCents(200L).status("REFUNDING").build();
    }

    private void stubLocal() {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(refund("REFUNDING"));
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order());
    }

    private void call(String body) {
        service.handleNotify("1700000000", "nonce", "sig", "serial", body);
    }

    @Test
    void invalidSignatureReturns401WithoutProcessing() {
        when(verifier.verify(any(), any(), any(), any(), any())).thenReturn(false);
        var ack = service.handleNotify("t", "n", "s", "serial", "{}");
        assertEquals(401, ack.httpStatus());
        assertEquals("FAIL", ack.code());
        verify(refundMapper, never()).findByRefundNo(anyString());
    }

    @Test
    void invalidJsonAndDecryptFailureReturn401() throws Exception {
        assertEquals(401, service.handleNotify("t", "n", "s", "serial", "not-json").httpStatus());

        ObjectNode root = objectMapper.createObjectNode();
        root.put("event_type", "REFUND.SUCCESS");
        ObjectNode resource = root.putObject("resource");
        resource.put("ciphertext", "invalid-cipher");
        resource.put("nonce", RESOURCE_NONCE);
        resource.put("associated_data", "");
        assertEquals(401, service.handleNotify("t", "n", "s", "serial",
                objectMapper.writeValueAsString(root)).httpStatus());
        verify(refundMapper, never()).findByRefundNo(anyString());
    }

    @Test
    void merchantMismatchOrMissingRefundNoReturns401() throws Exception {
        String wrongMch = "{\"mchid\":\"mch-other\",\"out_refund_no\":\"REF1\",\"amount\":{\"refund\":100,\"total\":200}}";
        assertEquals(401, service.handleNotify("t", "n", "s", "serial",
                body("REFUND.SUCCESS", wrongMch)).httpStatus());

        String missingRefundNo = "{\"mchid\":\"mch-1\",\"appid\":\"wx-app\",\"amount\":{\"refund\":100,\"total\":200}}";
        assertEquals(401, service.handleNotify("t", "n", "s", "serial",
                body("REFUND.SUCCESS", missingRefundNo)).httpStatus());
        verify(refundMapper, never()).findByRefundNo(anyString());
    }

    @Test
    void unknownRefundIsAcknowledgedWithoutSideEffects() throws Exception {
        when(refundMapper.findByRefundNo("REF1")).thenReturn(null);
        var ack = service.handleNotify("t", "n", "s", "serial",
                body("REFUND.SUCCESS", plain("REFUND.SUCCESS", "SUCCESS", "100", "200")));
        assertEquals(200, ack.httpStatus());
        assertEquals("SUCCESS", ack.code());
        verify(settlementService, never()).markSuccess(anyString(), any());
        verify(stateService, never()).markFailed(anyString(), anyString(), anyString(), any());
    }

    @Test
    void orderOrAmountMismatchAlertsAndAcknowledgesWithoutSettlement() throws Exception {
        stubLocal();
        String wrongOrder = plain("REFUND.SUCCESS", "SUCCESS", "100", "200").replace("\"ORD1\"", "\"ORD-OTHER\"");
        assertEquals(200, service.handleNotify("t", "n", "s", "serial",
                body("REFUND.SUCCESS", wrongOrder)).httpStatus());
        verify(alertService).paymentAbnormal(eq("REFUND_NOTIFY_ORDER_MISMATCH"), eq("ORD1"), eq("REF1"), any());

        String wrongAmount = plain("REFUND.SUCCESS", "SUCCESS", "99", "200");
        assertEquals(200, service.handleNotify("t", "n", "s", "serial",
                body("REFUND.SUCCESS", wrongAmount)).httpStatus());
        verify(alertService).paymentAbnormal("REFUND_NOTIFY_AMOUNT_MISMATCH", "ORD1", "REF1", 99L);

        String wrongTotal = plain("REFUND.SUCCESS", "SUCCESS", "100", "999");
        assertEquals(200, service.handleNotify("t", "n", "s", "serial",
                body("REFUND.SUCCESS", wrongTotal)).httpStatus());
        verify(alertService).paymentAbnormal("REFUND_NOTIFY_TOTAL_MISMATCH", "ORD1", "REF1", 999L);
        verify(settlementService, never()).markSuccess(anyString(), any());
    }

    @Test
    void successEventSettlesRefundIdempotently() throws Exception {
        stubLocal();
        var ack = service.handleNotify("t", "n", "s", "serial",
                body("REFUND.SUCCESS", plain("REFUND.SUCCESS", "SUCCESS", "100", "200")));
        assertEquals(200, ack.httpStatus());
        assertEquals("SUCCESS", ack.code());
        verify(settlementService).markSuccess("REF1", "WX-R1");
    }

    @Test
    void abnormalAndClosedEventsMarkRefundFailed() throws Exception {
        stubLocal();
        assertEquals(200, service.handleNotify("t", "n", "s", "serial",
                body("REFUND.ABNORMAL", plain("REFUND.ABNORMAL", "ABNORMAL", "100", "200"))).httpStatus());
        verify(stateService).markFailed("REF1", "ABNORMAL", "微信退款状态为 ABNORMAL", "WX-R1");

        assertEquals(200, service.handleNotify("t", "n", "s", "serial",
                body("REFUND.CLOSED", plain("REFUND.CLOSED", "CLOSED", "100", "200"))).httpStatus());
        verify(stateService).markFailed("REF1", "CLOSED", "微信退款状态为 CLOSED", "WX-R1");
    }

    @Test
    void processingEventIsAcknowledgedWithoutStateChange() throws Exception {
        stubLocal();
        var ack = service.handleNotify("t", "n", "s", "serial",
                body("REFUND.PROCESSING", plain("REFUND.PROCESSING", "PROCESSING", "100", "200")));
        assertEquals(200, ack.httpStatus());
        verify(settlementService, never()).markSuccess(anyString(), any());
        verify(stateService, never()).markFailed(anyString(), anyString(), anyString(), any());
    }

    @Test
    void unexpectedErrorReturns500() throws Exception {
        when(refundMapper.findByRefundNo("REF1")).thenThrow(new RuntimeException("db down"));
        var ack = service.handleNotify("t", "n", "s", "serial",
                body("REFUND.SUCCESS", plain("REFUND.SUCCESS", "SUCCESS", "100", "200")));
        assertEquals(500, ack.httpStatus());
        assertEquals("FAIL", ack.code());
    }
}
