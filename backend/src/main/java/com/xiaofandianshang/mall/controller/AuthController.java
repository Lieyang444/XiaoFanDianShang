package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.AuthResponse;
import com.xiaofandianshang.mall.service.AuthRequestParser;
import com.xiaofandianshang.mall.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final AuthRequestParser requestParser;

    @PostMapping("/login")
    public AuthResponse login(HttpServletRequest request) {
        return authService.login(requestParser.parseLogin(request));
    }

    @PostMapping("/wechat-login")
    public AuthResponse wechatLogin(HttpServletRequest request) {
        return authService.wechatLogin(requestParser.parseWechatLogin(request));
    }
}
