package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.PayParamsResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HexFormat;

/**
 * 开发/测试环境 mock 支付网关：不访问网络，返回模拟 payParams，由 PaymentService 走内部确认逻辑同步成功。
 */
@Component
@RequiredArgsConstructor
public class MockPayGateway implements PayGateway {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Clock clock;

    @Override
    public PayParamsResponse prepay(PayPrepayCommand command) {
        LocalDateTime now = LocalDateTime.now(clock);
        byte[] nonceBytes = new byte[16];
        RANDOM.nextBytes(nonceBytes);
        String nonce = HexFormat.of().formatHex(nonceBytes);
        return new PayParamsResponse(
                "mock-appid",
                String.valueOf(now.atZone(clock.getZone()).toEpochSecond()),
                nonce,
                "prepay_id=MOCK" + nonce,
                "RSA",
                "mock-sign");
    }
}
