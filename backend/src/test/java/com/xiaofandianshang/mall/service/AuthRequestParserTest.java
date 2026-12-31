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
        WechatLoginRequest ok = parser.parseWechatLogin(jsonRequest(
                "{\"code\":\"abc\",\"nickname\":\"小明\",\"avatarUrl\":\"https://example.com/a.png\"}"));
        assertEquals("abc", ok.code());
        assertEquals("小明", ok.nickname());
        assertEquals("https://example.com/a.png", ok.avatarUrl());

        WechatLoginRequest relative = parser.parseWechatLogin(jsonRequest(
                "{\"code\":\"abc\",\"avatarUrl\":\"/api/files/avatars/550e8400-e29b-41d4-a716-446655440000.png\"}"));
        assertEquals("/api/files/avatars/550e8400-e29b-41d4-a716-446655440000.png", relative.avatarUrl());

        BusinessException missing = assertThrows(BusinessException.class,
                () -> parser.parseWechatLogin(jsonRequest("{}")));
        assertTrue(missing.getFieldErrors().containsKey("code"));

        BusinessException unknown = assertThrows(BusinessException.class,
                () -> parser.parseWechatLogin(jsonRequest("{\"code\":\"abc\",\"openid\":\"x\"}")));
        assertTrue(unknown.getFieldErrors().containsKey("openid"));

        BusinessException badAvatar = assertThrows(BusinessException.class,
                () -> parser.parseWechatLogin(jsonRequest("{\"code\":\"abc\",\"avatarUrl\":\"javascript:alert(1)\"}")));
        assertTrue(badAvatar.getFieldErrors().containsKey("avatarUrl"));
    }

    @Test
    void validatesProfileAndAdminStatus() {
        var profile = parser.parseUpdateProfile(jsonRequest("{\"nickname\":\" 新昵称 \"}"));
        assertEquals("新昵称", profile.nickname());

        BusinessException bad = assertThrows(BusinessException.class,
                () -> parser.parseUpdateProfile(jsonRequest("{\"nickname\":\"\"}")));
        assertTrue(bad.getFieldErrors().containsKey("nickname"));

        var clearAvatar = parser.parseUpdateProfile(jsonRequest("{\"avatarUrl\":null}"));
        assertTrue(clearAvatar.avatarUrlProvided());
        org.junit.jupiter.api.Assertions.assertNull(clearAvatar.avatarUrl());

        var clearAvatarEmpty = parser.parseUpdateProfile(jsonRequest("{\"avatarUrl\":\"\"}"));
        assertTrue(clearAvatarEmpty.avatarUrlProvided());
        org.junit.jupiter.api.Assertions.assertNull(clearAvatarEmpty.avatarUrl());

        var phoneOnly = parser.parseUpdateProfile(jsonRequest("{\"phone\":\" 13912345678 \"}"));
        assertEquals("13912345678", phoneOnly.phone());
        org.junit.jupiter.api.Assertions.assertNull(phoneOnly.nickname());

        BusinessException badPhone = assertThrows(BusinessException.class,
                () -> parser.parseUpdateProfile(jsonRequest("{\"phone\":\"12345\"}")));
        assertTrue(badPhone.getFieldErrors().containsKey("phone"));

        BusinessException badAvatar = assertThrows(BusinessException.class,
                () -> parser.parseUpdateProfile(jsonRequest("{\"avatarUrl\":\"data:image/png;base64,AA\"}")));
        assertTrue(badAvatar.getFieldErrors().containsKey("avatarUrl"));

        BusinessException empty = assertThrows(BusinessException.class,
                () -> parser.parseUpdateProfile(jsonRequest("{}")));
        assertTrue(empty.getFieldErrors().containsKey("_request"));

        BusinessException unknown = assertThrows(BusinessException.class,
                () -> parser.parseUpdateProfile(jsonRequest("{\"email\":\"x@example.com\"}")));
        assertTrue(unknown.getFieldErrors().containsKey("email"));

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

    @Test
    void parsesSmsCodeAndPhoneLoginWithStrictValidation() {
        assertEquals("13800000000", parser.parseSmsCode(jsonRequest("{\"phone\":\" 13800000000 \"}")).phone());

        BusinessException badPhone = assertThrows(BusinessException.class,
                () -> parser.parseSmsCode(jsonRequest("{\"phone\":\"12345\"}")));
        assertTrue(badPhone.getFieldErrors().containsKey("phone"));
        BusinessException missingPhone = assertThrows(BusinessException.class,
                () -> parser.parseSmsCode(jsonRequest("{}")));
        assertTrue(missingPhone.getFieldErrors().containsKey("phone"));
        BusinessException extra = assertThrows(BusinessException.class,
                () -> parser.parseSmsCode(jsonRequest("{\"phone\":\"13800000000\",\"code\":\"123456\"}")));
        assertTrue(extra.getFieldErrors().containsKey("code"));

        var login = parser.parsePhoneLogin(jsonRequest("{\"phone\":\"13800000000\",\"code\":\" 123456 \"}"));
        assertEquals("13800000000", login.phone());
        assertEquals("123456", login.code());

        BusinessException badCode = assertThrows(BusinessException.class,
                () -> parser.parsePhoneLogin(jsonRequest("{\"phone\":\"13800000000\",\"code\":\"12345\"}")));
        assertTrue(badCode.getFieldErrors().containsKey("code"));
        BusinessException nonDigit = assertThrows(BusinessException.class,
                () -> parser.parsePhoneLogin(jsonRequest("{\"phone\":\"13800000000\",\"code\":\"abcdef\"}")));
        assertTrue(nonDigit.getFieldErrors().containsKey("code"));
        BusinessException missingCode = assertThrows(BusinessException.class,
                () -> parser.parsePhoneLogin(jsonRequest("{\"phone\":\"13800000000\"}")));
        assertTrue(missingCode.getFieldErrors().containsKey("code"));
        BusinessException bothBad = assertThrows(BusinessException.class,
                () -> parser.parsePhoneLogin(jsonRequest("{\"phone\":\"x\",\"code\":null}")));
        assertTrue(bothBad.getFieldErrors().containsKey("phone"));
        assertTrue(bothBad.getFieldErrors().containsKey("code"));
    }
}
