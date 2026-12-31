package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.AuthResponse;
import com.xiaofandianshang.mall.dto.SmsCodeResponse;
import com.xiaofandianshang.mall.service.AuthRequestParser;
import com.xiaofandianshang.mall.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(name = "认证", description = "运营账号密码登录与买家微信/手机号验证码登录（公开接口，不要求 Idempotency-Key）")
public class AuthController {

    private final AuthService authService;
    private final AuthRequestParser requestParser;

    @PostMapping("/login")
    @Operation(summary = "运营账号登录", description = "请求体 { username, password }；仅 ADMIN 角色可登录成功，返回 JWT 与用户信息")
    public AuthResponse login(HttpServletRequest request) {
        return authService.login(requestParser.parseLogin(request));
    }

    @PostMapping("/wechat-login")
    @Operation(summary = "买家微信登录", description = "请求体 { code, nickname?, avatarUrl? }；dev mock 模式下任意 code 生成稳定买家账号")
    public AuthResponse wechatLogin(HttpServletRequest request) {
        return authService.wechatLogin(requestParser.parseWechatLogin(request));
    }

    @PostMapping("/sms-code")
    @Operation(summary = "发送买家登录验证码", description = "请求体 { phone }；dev mock 模式返回固定验证码 mockCode，60 秒冷却")
    public SmsCodeResponse sendSmsCode(HttpServletRequest request) {
        return authService.sendSmsCode(requestParser.parseSmsCode(request));
    }

    @PostMapping("/phone-login")
    @Operation(summary = "买家手机号验证码登录", description = "请求体 { phone, code }；按手机号复用或自动创建 BUYER 账号，返回 JWT 与用户信息")
    public AuthResponse phoneLogin(HttpServletRequest request) {
        return authService.phoneLogin(requestParser.parsePhoneLogin(request));
    }
}
