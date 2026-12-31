package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.dto.ConfirmPaymentCommand;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.repository.OrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WechatPayNotifyServiceTest {

    private static final String API_V3_KEY = "0123456789abcdef0123456789abcdef";
    private static final String PLATFORM_SERIAL = "PLATFORM-SERIAL";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private final long nowEpoch = clock.instant().getEpochSecond();

    @TempDir
    Path tempDir;

    private KeyPair platformKeys;
    private WxPayProperties properties;
    private OrderMapper orderMapper;
    private RecordingConfirmationService confirmationService;
    private WechatPayNotifyService service;

    record SignedNotify(String timestamp, String nonce, String signature, String serial, String body) {
    }

    record Anomaly(String orderNo, String transactionId, Long amountCents, String rawCallback, String reason) {
    }

    static class RecordingConfirmationService extends PaymentConfirmationService {
        final List<ConfirmPaymentCommand> confirmed = new ArrayList<>();
        final List<Anomaly> anomalies = new ArrayList<>();
        RuntimeException confirmError;

        RecordingConfirmationService() {
            super(null, null, null, null, Clock.systemDefaultZone(), null, null);
        }

        @Override
        public void confirm(ConfirmPaymentCommand command) {
            if (confirmError != null) {
                throw confirmError;
            }
            confirmed.add(command);
        }

        @Override
        public void recordAnomaly(String orderNo, String transactionId, Long amountCents,
                                  String rawCallback, String reason) {
            anomalies.add(new Anomaly(orderNo, transactionId, amountCents, rawCallback, reason));
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        platformKeys = generator.generateKeyPair();
        Path publicKeyFile = tempDir.resolve("platform_public.pem");
        String publicBase64 = Base64.getEncoder().encodeToString(platformKeys.getPublic().getEncoded());
        Files.writeString(publicKeyFile, "-----BEGIN PUBLIC KEY-----\n" + publicBase64 + "\n-----END PUBLIC KEY-----\n",
                StandardCharsets.UTF_8);
        properties = new WxPayProperties();
        properties.setMock(false);
        properties.setNotifyUrl("https://example.com/api/payments/wechat/notify");
        WxPayProperties.Wxpay wxpay = properties.getWxpay();
        wxpay.setAppid("wx-app");
        wxpay.setMchid("mch-1");
        wxpay.setApiV3Key(API_V3_KEY);
        wxpay.setCertSerial("MERCHANT-SERIAL");
        wxpay.setPlatformSerial(PLATFORM_SERIAL);
        wxpay.setPlatformCertPath(publicKeyFile.toString());
        orderMapper = mock(OrderMapper.class);
        confirmationService = new RecordingConfirmationService();
        WechatPaySignatureVerifier verifier = new WechatPaySignatureVerifier(properties, clock);
        service = new WechatPayNotifyService(verifier, properties, orderMapper, confirmationService, objectMapper,
                mock(AlertService.class));
    }

    private Order order() {
        return Order.builder().id(100L).orderNo("ORD1").userId(1L).totalAmountCents(15800L)
                .status("PENDING_PAY").createdAt(LocalDateTime.of(2026, 12, 31, 13, 20, 0)).build();
    }

    private SignedNotify sign(String body, long timestampSeconds) throws Exception {
        String timestamp = String.valueOf(timestampSeconds);
        String nonce = "header-nonce";
        String message = timestamp + "\n" + nonce + "\n" + body + "\n";
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(platformKeys.getPrivate());
        signer.update(message.getBytes(StandardCharsets.UTF_8));
        String signature = Base64.getEncoder().encodeToString(signer.sign());
        return new SignedNotify(timestamp, nonce, signature, PLATFORM_SERIAL, body);
    }

    private SignedNotify notify(String eventType, String tradeState, String orderNo, String transactionId,
                                Long total, String currency, String mchid, String appid) throws Exception {
        return notify(eventType, tradeState, orderNo, transactionId, total, currency, mchid, appid, nowEpoch);
    }

    private SignedNotify notify(String eventType, String tradeState, String orderNo, String transactionId,
                                Long total, String currency, String mchid, String appid, long timestampSeconds)
            throws Exception {
        ObjectNode transaction = objectMapper.createObjectNode();
        transaction.put("trade_state", tradeState);
        transaction.put("out_trade_no", orderNo);
        transaction.put("transaction_id", transactionId);
        transaction.put("mchid", mchid);
        transaction.put("appid", appid);
        transaction.put("success_time", "2026-12-31T13:44:00+08:00");
        ObjectNode amount = transaction.putObject("amount");
        if (total != null) {
            amount.put("total", total);
        }
        amount.put("currency", currency);
        String plaintext = objectMapper.writeValueAsString(transaction);

        String resourceNonce = "abcdefghijkl";
        String associatedData = "transaction";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,
                new SecretKeySpec(API_V3_KEY.getBytes(StandardCharsets.UTF_8), "AES"),
                new GCMParameterSpec(128, resourceNonce.getBytes(StandardCharsets.UTF_8)));
        cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
        String ciphertext = Base64.getEncoder().encodeToString(cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8)));

        ObjectNode root = objectMapper.createObjectNode();
        root.put("id", "notify-1");
        root.put("event_type", eventType);
        ObjectNode resource = root.putObject("resource");
        resource.put("algorithm", "AEAD_AES_256_GCM");
        resource.put("ciphertext", ciphertext);
        resource.put("associated_data", associatedData);
        resource.put("nonce", resourceNonce);
        resource.put("original_type", "transaction");
        return sign(objectMapper.writeValueAsString(root), timestampSeconds);
    }

    private WechatPayNotifyService.NotifyAck handle(SignedNotify notify) {
        return service.handleNotify(notify.timestamp(), notify.nonce(), notify.signature(), notify.serial(),
                notify.body());
    }

    @Test
    void successfulCallbackConfirmsPaymentAndReturnsSuccess() throws Exception {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order());
        SignedNotify signed = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-1", "wx-app");

        var ack = handle(signed);

        assertEquals(200, ack.httpStatus());
        assertEquals("SUCCESS", ack.code());
        assertEquals("成功", ack.message());
        assertEquals(1, confirmationService.confirmed.size());
        ConfirmPaymentCommand command = confirmationService.confirmed.get(0);
        assertEquals("ORD1", command.orderNo());
        assertEquals("WX-TXN-1", command.transactionId());
        assertEquals(15800L, command.amountCents());
        assertEquals(LocalDateTime.of(2026, 12, 31, 13, 44, 0), command.paidAt());
        assertEquals(signed.body(), command.rawCallback());
        assertTrue(confirmationService.anomalies.isEmpty());
    }

    @Test
    void invalidSignatureReturns401WithoutWrites() throws Exception {
        SignedNotify valid = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-1", "wx-app");
        SignedNotify tampered = new SignedNotify(valid.timestamp(), valid.nonce(),
                valid.signature().substring(0, valid.signature().length() - 4) + "AAAA",
                valid.serial(), valid.body());

        var ack = handle(tampered);

        assertEquals(401, ack.httpStatus());
        assertEquals("FAIL", ack.code());
        assertTrue(confirmationService.confirmed.isEmpty());
        assertTrue(confirmationService.anomalies.isEmpty());
        verifyNoInteractions(orderMapper);
    }

    @Test
    void missingSignatureHeadersReturn401() {
        var ack = service.handleNotify(null, null, null, null, "{}");
        assertEquals(401, ack.httpStatus());
        assertEquals("FAIL", ack.code());
        assertTrue(confirmationService.confirmed.isEmpty());
        verifyNoInteractions(orderMapper);
    }

    @Test
    void expiredTimestampReturns401() throws Exception {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order());
        SignedNotify old = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-1", "wx-app", nowEpoch - 600L);

        var ack = handle(old);

        assertEquals(401, ack.httpStatus());
        assertEquals("FAIL", ack.code());
        assertTrue(confirmationService.confirmed.isEmpty());
        verifyNoInteractions(orderMapper);
    }

    @Test
    void serialMismatchReturns401() throws Exception {
        SignedNotify valid = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-1", "wx-app");
        SignedNotify wrongSerial = new SignedNotify(valid.timestamp(), valid.nonce(),
                valid.signature(), "OTHER-SERIAL", valid.body());

        var ack = handle(wrongSerial);

        assertEquals(401, ack.httpStatus());
        assertEquals("FAIL", ack.code());
        assertTrue(confirmationService.confirmed.isEmpty());
        verifyNoInteractions(orderMapper);
    }

    @Test
    void decryptFailureReturns401WithoutWrites() throws Exception {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("id", "notify-1");
        root.put("event_type", "TRANSACTION.SUCCESS");
        ObjectNode resource = root.putObject("resource");
        resource.put("ciphertext", "not-valid-ciphertext");
        resource.put("nonce", "abcdefghijkl");
        resource.put("associated_data", "transaction");
        SignedNotify signed = sign(objectMapper.writeValueAsString(root), nowEpoch);

        var ack = handle(signed);

        assertEquals(401, ack.httpStatus());
        assertEquals("FAIL", ack.code());
        assertTrue(confirmationService.confirmed.isEmpty());
        verifyNoInteractions(orderMapper);
    }

    @Test
    void malformedBodyWithValidSignatureReturns401() throws Exception {
        SignedNotify signed = sign("not-json", nowEpoch);

        var ack = handle(signed);

        assertEquals(401, ack.httpStatus());
        assertEquals("FAIL", ack.code());
        assertTrue(confirmationService.confirmed.isEmpty());
        verifyNoInteractions(orderMapper);
    }

    @Test
    void nonSuccessOrClosedNoticeReturns200WithoutWrites() throws Exception {
        SignedNotify closedEvent = notify("TRANSACTION.CLOSED", "SUCCESS", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-1", "wx-app");
        var ack1 = handle(closedEvent);
        assertEquals(200, ack1.httpStatus());
        assertEquals("SUCCESS", ack1.code());

        SignedNotify notPaid = notify("TRANSACTION.SUCCESS", "NOTPAY", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-1", "wx-app");
        var ack2 = handle(notPaid);
        assertEquals(200, ack2.httpStatus());
        assertEquals("SUCCESS", ack2.code());
        assertTrue(confirmationService.confirmed.isEmpty());
        assertTrue(confirmationService.anomalies.isEmpty());
        verifyNoInteractions(orderMapper);
    }

    @Test
    void merchantOrAppMismatchReturns401WithoutWrites() throws Exception {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order());
        SignedNotify wrongMchid = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-other", "wx-app");
        var ack1 = handle(wrongMchid);
        assertEquals(401, ack1.httpStatus());
        assertEquals("FAIL", ack1.code());

        SignedNotify wrongAppid = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-1", "wx-other");
        var ack2 = handle(wrongAppid);
        assertEquals(401, ack2.httpStatus());
        assertEquals("FAIL", ack2.code());
        assertTrue(confirmationService.confirmed.isEmpty());
        assertTrue(confirmationService.anomalies.isEmpty());
    }

    @Test
    void missingOrderReturns200SuccessAndLogsAlarm() throws Exception {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(null);
        SignedNotify signed = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-1", "wx-app");

        var ack = handle(signed);

        assertEquals(200, ack.httpStatus());
        assertEquals("SUCCESS", ack.code());
        assertTrue(confirmationService.confirmed.isEmpty());
        assertTrue(confirmationService.anomalies.isEmpty());
    }

    @Test
    void amountOrCurrencyMismatchRecordsAnomalyAndReturns200Success() throws Exception {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order());
        SignedNotify amountMismatch = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-1",
                100L, "CNY", "mch-1", "wx-app");

        var ack1 = handle(amountMismatch);

        assertEquals(200, ack1.httpStatus());
        assertEquals("SUCCESS", ack1.code());
        assertEquals(1, confirmationService.anomalies.size());
        Anomaly anomaly = confirmationService.anomalies.get(0);
        assertEquals("ORD1", anomaly.orderNo());
        assertEquals("WX-TXN-1", anomaly.transactionId());
        assertEquals(100L, anomaly.amountCents());
        assertEquals(amountMismatch.body(), anomaly.rawCallback());
        assertEquals("PAYMENT_MISMATCH", anomaly.reason());
        assertTrue(confirmationService.confirmed.isEmpty());

        SignedNotify currencyMismatch = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-2",
                15800L, "USD", "mch-1", "wx-app");
        var ack2 = handle(currencyMismatch);
        assertEquals(200, ack2.httpStatus());
        assertEquals(2, confirmationService.anomalies.size());
        assertEquals("WX-TXN-2", confirmationService.anomalies.get(1).transactionId());
    }

    @Test
    void internalFailureReturns500Fail() throws Exception {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order());
        SignedNotify signed = notify("TRANSACTION.SUCCESS", "SUCCESS", "ORD1", "WX-TXN-1",
                15800L, "CNY", "mch-1", "wx-app");
        confirmationService.confirmError = new RuntimeException("db down");

        var ack = handle(signed);

        assertEquals(500, ack.httpStatus());
        assertEquals("FAIL", ack.code());
        assertEquals("系统繁忙", ack.message());
    }
}
