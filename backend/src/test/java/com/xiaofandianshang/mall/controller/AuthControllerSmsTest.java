package com.xiaofandianshang.mall.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.xiaofandianshang.mall.config.GlobalExceptionHandler;
import com.xiaofandianshang.mall.dto.AuthResponse;
import com.xiaofandianshang.mall.dto.PhoneLoginRequest;
import com.xiaofandianshang.mall.dto.SmsCodeRequest;
import com.xiaofandianshang.mall.dto.SmsCodeResponse;
import com.xiaofandianshang.mall.dto.UserResponse;
import com.xiaofandianshang.mall.service.AuthRequestParser;
import com.xiaofandianshang.mall.service.AuthService;
import com.xiaofandianshang.mall.service.BusinessException;
import com.xiaofandianshang.mall.service.SmsCodeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthControllerSmsTest {

    private AuthService authService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        authService = mock(AuthService.class);
        AuthController controller = new AuthController(authService, new AuthRequestParser());
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @Test
    void sendSmsCodeIsPublicWithoutIdempotencyKey() throws Exception {
        when(authService.sendSmsCode(any(SmsCodeRequest.class)))
                .thenReturn(new SmsCodeResponse(300, "123456"));

        mockMvc.perform(post("/api/auth/sms-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800000000\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresInSeconds").value(300))
                .andExpect(jsonPath("$.mockCode").value("123456"));
    }

    @Test
    void sendSmsCodeValidatesPhoneWithFieldErrors() throws Exception {
        mockMvc.perform(post("/api/auth/sms-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"12345\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.error.fieldErrors.phone").exists());
    }

    @Test
    void phoneLoginReturnsTokenAndValidatesCode() throws Exception {
        UserResponse user = new UserResponse(50L, "web_abc", "用户5678", null, "BUYER", "active",
                LocalDateTime.parse("2026-12-31T18:00:00"), null, "139****5678");
        when(authService.phoneLogin(any(PhoneLoginRequest.class)))
                .thenReturn(new AuthResponse("jwt-token", user));

        mockMvc.perform(post("/api/auth/phone-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13912345678\",\"code\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("jwt-token"))
                .andExpect(jsonPath("$.user.role").value("BUYER"))
                .andExpect(jsonPath("$.user.phone").value("139****5678"));

        when(authService.phoneLogin(any(PhoneLoginRequest.class))).thenThrow(SmsCodeService.invalidCode());
        mockMvc.perform(post("/api/auth/phone-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13912345678\",\"code\":\"000000\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SMS_CODE"))
                .andExpect(jsonPath("$.error.fieldErrors.code").exists());
    }

    @Test
    void loginStaysAdminOnlyAndValidationErrorsSurface() throws Exception {
        when(authService.sendSmsCode(any(SmsCodeRequest.class)))
                .thenThrow(BusinessException.of(HttpStatus.SERVICE_UNAVAILABLE, "SMS_NOT_CONFIGURED", "短信服务未配置，请联系平台管理员"));
        mockMvc.perform(post("/api/auth/sms-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"13800000000\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("SMS_NOT_CONFIGURED"));

        when(authService.login(any())).thenThrow(BusinessException.of(HttpStatus.FORBIDDEN, "FORBIDDEN", "仅运营账号可登录管理后台"));
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"buyer\",\"password\":\"secret\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }
}
