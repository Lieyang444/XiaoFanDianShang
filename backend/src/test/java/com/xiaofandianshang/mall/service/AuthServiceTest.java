package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.LoginRequest;
import com.xiaofandianshang.mall.dto.UpdateProfileRequest;
import com.xiaofandianshang.mall.dto.WechatLoginRequest;
import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.entity.UserStatus;
import com.xiaofandianshang.mall.repository.UserMapper;
import com.xiaofandianshang.mall.security.JwtTokenProvider;
import com.xiaofandianshang.mall.config.JwtProperties;
import com.xiaofandianshang.mall.config.WechatProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private UserMapper userMapper;
    private PasswordEncoder passwordEncoder;
    private JwtTokenProvider jwtTokenProvider;
    private WechatProperties wechatProperties;
    private AuthService service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        passwordEncoder = mock(PasswordEncoder.class);
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret("unit-test-jwt-secret-key-with-enough-length-123456");
        jwtProperties.setExpirationMs(60000L);
        jwtTokenProvider = new JwtTokenProvider(jwtProperties);
        wechatProperties = new WechatProperties();
        wechatProperties.setMock(true);
        Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new AuthService(userMapper, passwordEncoder, jwtTokenProvider, wechatProperties,
                new ObjectMapper(), clock, mock(SmsCodeService.class));
    }

    private User user(Long id, String username, String role, String status) {
        return User.builder().id(id).username(username).nickname("测试").role(role).status(status)
                .passwordHash("hash").openid("openid-" + id).build();
    }

    @Test
    void adminLoginSuccess() {
        User admin = user(1L, "admin", "ADMIN", UserStatus.ACTIVE);
        when(userMapper.findByUsername("admin")).thenReturn(admin);
        when(passwordEncoder.matches("admin123", "hash")).thenReturn(true);

        var response = service.login(new LoginRequest(" admin ", "admin123"));

        assertNotNull(response.token());
        org.junit.jupiter.api.Assertions.assertTrue(jwtTokenProvider.validateToken(response.token()));
        assertEquals("ADMIN", response.user().role());
    }

    @Test
    void buyerPasswordLoginIsForbidden() {
        User buyer = user(2L, "buyer", "BUYER", UserStatus.ACTIVE);
        when(userMapper.findByUsername("buyer")).thenReturn(buyer);
        when(passwordEncoder.matches("secret123", "hash")).thenReturn(true);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.login(new LoginRequest("buyer", "secret123")));
        assertEquals("FORBIDDEN", ex.getCode());
        assertEquals(403, ex.getStatus().value());
    }

    @Test
    void wrongCredentialsNotEnumerable() {
        when(userMapper.findByUsername("ghost")).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.login(new LoginRequest("ghost", "x")));
        assertEquals("INVALID_CREDENTIALS", ex.getCode());
        assertEquals(401, ex.getStatus().value());
    }

    @Test
    void lockedOrDeletedAdminStatusMapping() {
        User locked = user(1L, "admin", "ADMIN", UserStatus.LOCKED);
        when(userMapper.findByUsername("admin")).thenReturn(locked);
        when(passwordEncoder.matches("p", "hash")).thenReturn(true);
        BusinessException lockEx = assertThrows(BusinessException.class,
                () -> service.login(new LoginRequest("admin", "p")));
        assertEquals(423, lockEx.getStatus().value());
        assertEquals("ACCOUNT_LOCKED", lockEx.getCode());

        User deleted = user(1L, "admin", "ADMIN", UserStatus.DELETED);
        when(userMapper.findByUsername("admin")).thenReturn(deleted);
        BusinessException deleteEx = assertThrows(BusinessException.class,
                () -> service.login(new LoginRequest("admin", "p")));
        assertEquals(401, deleteEx.getStatus().value());
        assertEquals("ACCOUNT_DELETED", deleteEx.getCode());
    }

    @Test
    void wechatMockLoginCreatesBuyerAndReusesOpenid() {
        User created = User.builder().id(10L).username("wx_x").nickname("微信用户").role("BUYER")
                .status(UserStatus.ACTIVE).openid("mock_openid").build();
        when(userMapper.findByOpenid(any())).thenReturn(null, created);
        when(userMapper.findByUsername(any())).thenReturn(null);
        when(userMapper.findById(10L)).thenReturn(created);
        when(userMapper.insert(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(10L);
            return 1;
        });

        var response = service.wechatLogin(new WechatLoginRequest("code-1", "小明", "https://example.com/a.png"));

        assertNotNull(response.token());
        assertEquals("BUYER", response.user().role());
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        assertEquals("BUYER", captor.getValue().getRole());
        assertEquals("小明", captor.getValue().getNickname());
        assertEquals("https://example.com/a.png", captor.getValue().getAvatarUrl());
        assertEquals(UserStatus.ACTIVE, captor.getValue().getStatus());

        var second = service.wechatLogin(new WechatLoginRequest("code-1", null, null));
        assertEquals(10L, second.user().id());
        verify(userMapper, never()).updateNickname(any(), anyString());
        verify(userMapper, never()).updateAvatar(any(), anyString());
    }

    @Test
    void wechatLoginUpdatesProfileForExistingUserWhenProvided() {
        User existing = user(10L, "wx_x", "BUYER", UserStatus.ACTIVE);
        User updated = User.builder().id(10L).username("wx_x").nickname("新昵称").role("BUYER")
                .status(UserStatus.ACTIVE).avatarUrl("/api/files/avatars/a.png").phone("13912345678").build();
        when(userMapper.findByOpenid(any())).thenReturn(existing);
        when(userMapper.findById(10L)).thenReturn(updated);

        var response = service.wechatLogin(new WechatLoginRequest("code-1", "新昵称", "/api/files/avatars/a.png"));

        verify(userMapper).updateNickname(10L, "新昵称");
        verify(userMapper).updateAvatar(10L, "/api/files/avatars/a.png");
        assertEquals("新昵称", response.user().nickname());
        assertEquals("/api/files/avatars/a.png", response.user().avatarUrl());
        assertEquals("139****5678", response.user().phone());
    }

    @Test
    void wechatLoginLockedAndDeletedRejected() {
        when(userMapper.findByOpenid(any())).thenReturn(user(3L, "wx_l", "BUYER", UserStatus.LOCKED));
        BusinessException locked = assertThrows(BusinessException.class,
                () -> service.wechatLogin(new WechatLoginRequest("code", null, null)));
        assertEquals(423, locked.getStatus().value());

        when(userMapper.findByOpenid(any())).thenReturn(user(4L, "wx_d", "BUYER", UserStatus.DELETED));
        BusinessException deleted = assertThrows(BusinessException.class,
                () -> service.wechatLogin(new WechatLoginRequest("code", null, null)));
        assertEquals(401, deleted.getStatus().value());
        assertEquals("ACCOUNT_DELETED", deleted.getCode());
        verify(userMapper, never()).updateNickname(any(), anyString());
    }

    @Test
    void wechatLoginReusesRacedUserOnDuplicateKey() {
        User raced = User.builder().id(11L).username("wx_raced").nickname("微信用户").role("BUYER")
                .status(UserStatus.ACTIVE).openid("mock_openid").build();
        when(userMapper.findByOpenid(any())).thenReturn(null, raced);
        when(userMapper.insert(any(User.class))).thenThrow(new org.springframework.dao.DuplicateKeyException("dup"));

        var response = service.wechatLogin(new WechatLoginRequest("code-race", null, null));
        assertEquals(11L, response.user().id());
    }

    @Test
    void wechatLoginReturnsBadGatewayWhenWechatReturnsErrCode() {
        wechatProperties.setMock(false);
        wechatProperties.setAppid("app");
        wechatProperties.setSecret("secret");
        AuthService failing = new AuthService(userMapper, passwordEncoder, jwtTokenProvider, wechatProperties,
                new ObjectMapper(), Clock.systemUTC(), mock(SmsCodeService.class)) {
            @Override
            protected String requestWechatSession(String appid, String secret, String code) {
                return "{\"errcode\":40029,\"errmsg\":\"invalid code\"}";
            }
        };

        BusinessException ex = assertThrows(BusinessException.class,
                () -> failing.wechatLogin(new WechatLoginRequest("bad-code", null, null)));
        assertEquals(502, ex.getStatus().value());
        assertEquals("WECHAT_LOGIN_FAILED", ex.getCode());
        verify(userMapper, never()).insert(any());
    }

    @Test
    void wechatLoginReturnsBadGatewayWhenWechatUnreachable() {
        wechatProperties.setMock(false);
        wechatProperties.setAppid("app");
        wechatProperties.setSecret("secret");
        AuthService failing = new AuthService(userMapper, passwordEncoder, jwtTokenProvider, wechatProperties,
                new ObjectMapper(), Clock.systemUTC(), mock(SmsCodeService.class)) {
            @Override
            protected String requestWechatSession(String appid, String secret, String code) throws Exception {
                throw new java.io.IOException("network down");
            }
        };

        BusinessException ex = assertThrows(BusinessException.class,
                () -> failing.wechatLogin(new WechatLoginRequest("bad-code", null, null)));
        assertEquals(502, ex.getStatus().value());
        assertEquals("WECHAT_LOGIN_FAILED", ex.getCode());
        verify(userMapper, never()).insert(any());
    }

    @Test
    void updateProfileValidatesNickname() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updateProfile(1L, new UpdateProfileRequest("   ", null, null)));
        assertEquals(400, ex.getStatus().value());
        assertEquals("nickname", ex.getFieldErrors().keySet().iterator().next());
    }

    @Test
    void updateProfileRejectsEmptyPayloadAndInvalidFields() {
        BusinessException empty = assertThrows(BusinessException.class,
                () -> service.updateProfile(1L, new UpdateProfileRequest(null, null, null)));
        assertEquals(400, empty.getStatus().value());
        assertEquals("_request", empty.getFieldErrors().keySet().iterator().next());

        BusinessException badAvatar = assertThrows(BusinessException.class,
                () -> service.updateProfile(1L, new UpdateProfileRequest(null, "javascript:alert(1)", null)));
        assertEquals("avatarUrl", badAvatar.getFieldErrors().keySet().iterator().next());

        BusinessException badPhone = assertThrows(BusinessException.class,
                () -> service.updateProfile(1L, new UpdateProfileRequest(null, null, "12345")));
        assertEquals("phone", badPhone.getFieldErrors().keySet().iterator().next());
    }

    @Test
    void updateProfileUpdatesProvidedFieldsAndReturnsMaskedPhone() {
        User existing = user(1L, "wx_a", "BUYER", UserStatus.ACTIVE);
        User updated = User.builder().id(1L).username("wx_a").nickname("新昵称").role("BUYER")
                .status(UserStatus.ACTIVE).avatarUrl(null).phone("13912345678").build();
        when(userMapper.findById(1L)).thenReturn(existing, updated);

        var response = service.updateProfile(1L, new UpdateProfileRequest(" 新昵称 ", null, "13912345678"));

        verify(userMapper).updateNickname(1L, "新昵称");
        verify(userMapper).updatePhone(1L, "13912345678");
        verify(userMapper, never()).updateAvatar(any(), any());
        assertEquals("139****5678", response.phone());
        assertEquals("新昵称", response.nickname());
    }

    @Test
    void updateProfileClearsAvatarWhenExplicitlyProvided() {
        User existing = user(1L, "wx_a", "BUYER", UserStatus.ACTIVE);
        existing.setAvatarUrl("/api/files/avatars/old.png");
        when(userMapper.findById(1L)).thenReturn(existing);

        service.updateProfile(1L, new UpdateProfileRequest(null, null, null, true));

        verify(userMapper).updateAvatar(1L, null);
        verify(userMapper, never()).updateNickname(any(), anyString());
    }

    @Test
    void deleteAccountMovesActiveToDeletedOnlyOnce() {
        when(userMapper.findById(1L)).thenReturn(user(1L, "u", "BUYER", UserStatus.ACTIVE));
        service.deleteAccount(1L);
        verify(userMapper).updateStatus(1L, UserStatus.DELETED);

        when(userMapper.findById(2L)).thenReturn(user(2L, "v", "BUYER", UserStatus.DELETED));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.deleteAccount(2L));
        assertEquals(401, ex.getStatus().value());
        verify(userMapper, never()).updateStatus(2L, UserStatus.DELETED);
    }
}
