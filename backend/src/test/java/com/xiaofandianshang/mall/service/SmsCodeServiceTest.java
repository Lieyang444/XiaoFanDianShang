package com.xiaofandianshang.mall.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.xiaofandianshang.mall.config.SmsProperties;
import com.xiaofandianshang.mall.service.SmsCodeService.SmsCodeResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmsCodeServiceTest {

    private SmsProperties properties;
    private MutableClock clock;
    private MockSmsCodeService service;

    @BeforeEach
    void setUp() {
        properties = new SmsProperties();
        properties.setMock(true);
        properties.setMockCode("123456");
        properties.setCodeTtlSeconds(300);
        properties.setCooldownSeconds(60);
        clock = new MutableClock(Instant.parse("2026-12-31T10:00:00Z"));
        service = new MockSmsCodeService(properties, clock);
    }

    @Test
    void sendValidPhoneReturnsMockCodeAndExpiry() {
        SmsCodeResult result = service.send(" 13800000000 ");
        assertEquals(300, result.expiresInSeconds());
        assertEquals("123456", result.mockCode());
    }

    @Test
    void invalidPhoneRejectedWithFieldError() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.send("12345"));
        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_REQUEST", ex.getCode());
        assertTrue(ex.getFieldErrors().containsKey("phone"));

        BusinessException blank = assertThrows(BusinessException.class, () -> service.send("   "));
        assertTrue(blank.getFieldErrors().containsKey("phone"));
    }

    @Test
    void configuredMockCodeIsUsedAndInvalidConfigFallsBack() {
        properties.setMockCode("654321");
        assertEquals("654321", service.send("13800000000").mockCode());

        SmsProperties invalid = new SmsProperties();
        invalid.setMockCode("abc");
        MockSmsCodeService fallback = new MockSmsCodeService(invalid, clock);
        assertEquals("123456", fallback.send("13800000001").mockCode());
    }

    @Test
    void cooldownRejectsWithinSixtySeconds() {
        service.send("13800000000");
        clock.advance(Duration.ofSeconds(59));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.send("13800000000"));
        assertEquals(429, ex.getStatus().value());
        assertEquals("SMS_CODE_RATE_LIMITED", ex.getCode());

        clock.advance(Duration.ofSeconds(1));
        assertEquals("123456", service.send("13800000000").mockCode());
    }

    @Test
    void consumeIsSingleUseAndRejectsWrongOrExpired() {
        service.send("13800000000");
        service.consume("13800000000", "123456");

        BusinessException reused = assertThrows(BusinessException.class,
                () -> service.consume("13800000000", "123456"));
        assertEquals(400, reused.getStatus().value());
        assertEquals("INVALID_SMS_CODE", reused.getCode());
        assertTrue(reused.getFieldErrors().containsKey("code"));

        clock.advance(Duration.ofSeconds(61));
        service.send("13800000002");
        BusinessException wrong = assertThrows(BusinessException.class,
                () -> service.consume("13800000002", "000000"));
        assertEquals("INVALID_SMS_CODE", wrong.getCode());

        clock.advance(Duration.ofSeconds(301));
        BusinessException expired = assertThrows(BusinessException.class,
                () -> service.consume("13800000002", "123456"));
        assertEquals("INVALID_SMS_CODE", expired.getCode());

        BusinessException neverSent = assertThrows(BusinessException.class,
                () -> service.consume("13900000000", "123456"));
        assertEquals("INVALID_SMS_CODE", neverSent.getCode());
    }

    @Test
    void unconfiguredServiceFailsWith503AndNoValidCode() {
        UnconfiguredSmsCodeService unconfigured = new UnconfiguredSmsCodeService();
        BusinessException send = assertThrows(BusinessException.class, () -> unconfigured.send("13800000000"));
        assertEquals(503, send.getStatus().value());
        assertEquals("SMS_NOT_CONFIGURED", send.getCode());

        BusinessException consume = assertThrows(BusinessException.class,
                () -> unconfigured.consume("13800000000", "123456"));
        assertEquals("INVALID_SMS_CODE", consume.getCode());
    }

    @Test
    void logOnlyContainsMaskedPhoneAndNoCode() {
        Logger logger = (Logger) LoggerFactory.getLogger(MockSmsCodeService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            service.send("13800000000");
        } finally {
            logger.detachAppender(appender);
        }
        assertFalse(appender.list.isEmpty());
        String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(logs.contains("138****0000"));
        assertFalse(logs.contains("13800000000"));
        assertFalse(logs.contains("123456"));
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Shanghai");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
