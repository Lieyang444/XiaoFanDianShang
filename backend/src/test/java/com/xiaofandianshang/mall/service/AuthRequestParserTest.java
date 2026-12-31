package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.LoginRequest;
import com.xiaofandianshang.mall.dto.WechatLoginRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthRequestParserTest {

    private final AuthRequestParser parser = new AuthRequestParser();

    private MockHttpServletRequest jsonRequest(String body) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    @Test
    void parsesLoginAndTrimsUsername() {
        var login = parser.parseLogin(jsonRequest("{\"username\":\" admin \",\"password\":\"admin123\"}"));
        assertEquals("admin", login.username());
        assertEquals("admin123", login.password());
    }

    @Test
    void rejectsUnknownFieldsOnLogin() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> parser.parseLogin(jsonRequest("{\"username\":\"admin\",\"password\":\"x\",\"rememberMe\":true}")));
        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_REQUEST", ex.getCode());
        assertTrue(ex.getFieldErrors().containsKey("rememberMe"));
    }

    @Test
    void parsesWechatLoginAndValidates() {
        WechatLoginRequest ok = parser.parseWechatLogin(jsonRequest("{\"code\":\"abc\",\"nickname\":\"小明\"}"));
        assertEquals("abc", ok.code());
        assertEquals("小明", ok.nickname());

        BusinessException missing = assertThrows(BusinessException.class,
                () -> parser.parseWechatLogin(jsonRequest("{}")));
        assertTrue(missing.getFieldErrors().containsKey("code"));

        BusinessException unknown = assertThrows(BusinessException.class,
                () -> parser.parseWechatLogin(jsonRequest("{\"code\":\"abc\",\"openid\":\"x\"}")));
        assertTrue(unknown.getFieldErrors().containsKey("openid"));
    }

    @Test
    void validatesProfileAndAdminStatus() {
        var profile = parser.parseUpdateProfile(jsonRequest("{\"nickname\":\" 新昵称 \"}"));
        assertEquals("新昵称", profile.nickname());

        BusinessException bad = assertThrows(BusinessException.class,
                () -> parser.parseUpdateProfile(jsonRequest("{\"nickname\":\"\"}")));
        assertTrue(bad.getFieldErrors().containsKey("nickname"));

        assertEquals("locked", parser.parseAdminUserStatus(jsonRequest("{\"status\":\"locked\"}")));
        BusinessException deleted = assertThrows(BusinessException.class,
                () -> parser.parseAdminUserStatus(jsonRequest("{\"status\":\"deleted\"}")));
        assertTrue(deleted.getFieldErrors().containsKey("status"));
    }

    @Test
    void rejectsUnsupportedMediaTypeAndInvalidJson() {
        MockHttpServletRequest wrongType = new MockHttpServletRequest("POST", "/api/auth/login");
        wrongType.setContentType("text/plain");
        wrongType.setContent("{}".getBytes(StandardCharsets.UTF_8));
        BusinessException mediaType = assertThrows(BusinessException.class, () -> parser.parseLogin(wrongType));
        assertEquals(415, mediaType.getStatus().value());

        BusinessException invalid = assertThrows(BusinessException.class,
                () -> parser.parseLogin(jsonRequest("{bad")));
        assertEquals(400, invalid.getStatus().value());

        BusinessException duplicateKey = assertThrows(BusinessException.class,
                () -> parser.parseLogin(jsonRequest("{\"username\":\"a\",\"username\":\"b\",\"password\":\"x\"}")));
        assertEquals(400, duplicateKey.getStatus().value());
    }

    @Test
    void rejectsOversizedBody() {
        String big = "{\"username\":\"" + "a".repeat(20000) + "\",\"password\":\"x\"}";
        BusinessException ex = assertThrows(BusinessException.class, () -> parser.parseLogin(jsonRequest(big)));
        assertEquals(413, ex.getStatus().value());
        assertEquals("PAYLOAD_TOO_LARGE", ex.getCode());
    }

    @Test
    void rejectsClientTimeFields() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> parser.parseLogin(jsonRequest("{\"username\":\"admin\",\"password\":\"x\",\"createdAt\":\"2026-01-01T00:00:00+08:00\"}")));
        assertTrue(ex.getFieldErrors().containsKey("createdAt"));
    }

    @Test
    void requestPathsAreStable() {
        HttpServletRequest request = jsonRequest("{}");
        assertEquals("/api/auth/login", request.getRequestURI());
    }
}
