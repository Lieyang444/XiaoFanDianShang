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
                new ObjectMapper(), clock);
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

        var response = service.wechatLogin(new WechatLoginRequest("code-1", "小明"));

        assertNotNull(response.token());
        assertEquals("BUYER", response.user().role());
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        assertEquals("BUYER", captor.getValue().getRole());
        assertEquals("小明", captor.getValue().getNickname());
        assertEquals(UserStatus.ACTIVE, captor.getValue().getStatus());

        var second = service.wechatLogin(new WechatLoginRequest("code-1", null));
        assertEquals(10L, second.user().id());
    }

    @Test
    void wechatLoginLockedAndDeletedRejected() {
        when(userMapper.findByOpenid(any())).thenReturn(user(3L, "wx_l", "BUYER", UserStatus.LOCKED));
        BusinessException locked = assertThrows(BusinessException.class,
                () -> service.wechatLogin(new WechatLoginRequest("code", null)));
        assertEquals(423, locked.getStatus().value());

        when(userMapper.findByOpenid(any())).thenReturn(user(4L, "wx_d", "BUYER", UserStatus.DELETED));
        BusinessException deleted = assertThrows(BusinessException.class,
                () -> service.wechatLogin(new WechatLoginRequest("code", null)));
        assertEquals(401, deleted.getStatus().value());
        assertEquals("ACCOUNT_DELETED", deleted.getCode());
    }

    @Test
    void updateProfileValidatesNickname() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.updateProfile(1L, new UpdateProfileRequest("   ")));
        assertEquals(400, ex.getStatus().value());
        assertEquals("nickname", ex.getFieldErrors().keySet().iterator().next());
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
