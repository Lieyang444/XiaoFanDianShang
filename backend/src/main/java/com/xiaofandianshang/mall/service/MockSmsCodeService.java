package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.SmsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * dev/测试环境的 mock 短信验证码服务：不真发短信，验证码固定（默认 123456），
 * 5 分钟有效、一次性使用、60 秒发送冷却。单实例内存存储，重启后失效。
 */
@Service
@ConditionalOnProperty(prefix = "app.sms", name = "mock", havingValue = "true")
public class MockSmsCodeService implements SmsCodeService {

    private static final Logger log = LoggerFactory.getLogger(MockSmsCodeService.class);
    private static final Pattern SIX_DIGITS = Pattern.compile("^\\d{6}$");
    private static final String DEFAULT_MOCK_CODE = "123456";

    private final SmsProperties properties;
    private final Clock clock;
    private final Map<String, CodeEntry> entries = new ConcurrentHashMap<>();

    public MockSmsCodeService(SmsProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public SmsCodeResult send(String rawPhone) {
        String phone = PhoneUtils.normalize(rawPhone);
        if (phone == null) {
            throw SmsCodeService.invalidPhone();
        }
        Instant now = clock.instant();
        String code = resolveMockCode();
        int ttlSeconds = Math.max(1, properties.getCodeTtlSeconds());
        int cooldownSeconds = Math.max(0, properties.getCooldownSeconds());
        Instant expiresAt = now.plusSeconds(ttlSeconds);
        CodeEntry[] cooldownRejected = new CodeEntry[1];
        entries.compute(phone, (key, existing) -> {
            if (existing != null && cooldownSeconds > 0
                    && now.isBefore(existing.lastSentAt.plusSeconds(cooldownSeconds))) {
                cooldownRejected[0] = existing;
                return existing;
            }
            CodeEntry created = new CodeEntry(code, expiresAt, now);
            return created;
        });
        if (cooldownRejected[0] != null) {
            throw BusinessException.of(HttpStatus.TOO_MANY_REQUESTS, "SMS_CODE_RATE_LIMITED", "验证码发送过于频繁，请稍后再试");
        }
        log.info("买家登录验证码已生成 phone={} expiresInSeconds={} mock={}", PhoneUtils.maskPhone(phone), ttlSeconds, properties.isMock());
        return new SmsCodeResult(ttlSeconds, code);
    }

    @Override
    public void consume(String phone, String code) {
        String normalized = PhoneUtils.normalize(phone);
        if (normalized == null || code == null) {
            throw SmsCodeService.invalidCode();
        }
        CodeEntry entry = entries.get(normalized);
        if (entry == null) {
            throw SmsCodeService.invalidCode();
        }
        boolean matched;
        synchronized (entry) {
            matched = entry.code.equals(code) && !clock.instant().isAfter(entry.expiresAt);
            if (matched) {
                entries.remove(normalized, entry);
            }
        }
        if (!matched) {
            throw SmsCodeService.invalidCode();
        }
    }

    private String resolveMockCode() {
        String configured = properties.getMockCode();
        if (configured != null) {
            String trimmed = configured.trim();
            if (SIX_DIGITS.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return DEFAULT_MOCK_CODE;
    }

    private static final class CodeEntry {
        private final String code;
        private final Instant expiresAt;
        private final Instant lastSentAt;

        private CodeEntry(String code, Instant expiresAt, Instant lastSentAt) {
            this.code = code;
            this.expiresAt = expiresAt;
            this.lastSentAt = lastSentAt;
        }
    }
}
