package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.service.WechatPayNotifyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/payments/wechat")
@RequiredArgsConstructor
@Tag(name = "支付回调", description = "微信支付 APIv3 支付结果通知（公开端点，平台证书验签）")
public class WechatPayNotifyController {

    private final WechatPayNotifyService notifyService;

    @PostMapping(value = "/notify", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "微信支付结果通知",
            description = "公开端点（无需 Bearer 与 Idempotency-Key）；校验 Wechatpay-Timestamp（±5 分钟）、Wechatpay-Nonce、"
                    + "Wechatpay-Serial 与 Wechatpay-Signature 平台证书签名并 AES-256-GCM 解密。应答为微信规范体 "
                    + "{code,message}：成功/重复/乱序 200 SUCCESS，验签/解密/商户失败 401 FAIL，内部异常 500 FAIL")
    public ResponseEntity<Map<String, String>> notify(
            @RequestHeader(value = "Wechatpay-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "Wechatpay-Nonce", required = false) String nonce,
            @RequestHeader(value = "Wechatpay-Signature", required = false) String signature,
            @RequestHeader(value = "Wechatpay-Serial", required = false) String serial,
            @RequestBody(required = false) String body) {
        WechatPayNotifyService.NotifyAck ack = notifyService.handleNotify(timestamp, nonce, signature, serial, body);
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("code", ack.code());
        payload.put("message", ack.message());
        return ResponseEntity.status(ack.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload);
    }
}
