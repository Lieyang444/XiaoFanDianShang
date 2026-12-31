package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.config.JwtProperties;
import com.xiaofandianshang.mall.config.WechatProperties;
import com.xiaofandianshang.mall.dto.PhoneLoginRequest;
import com.xiaofandianshang.mall.dto.SmsCodeRequest;
import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.entity.UserStatus;
import com.xiaofandianshang.mall.repository.UserMapper;
import com.xiaofandianshang.mall.security.JwtTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServicePhoneLoginTest {

    private static final String PHONE = "13912345678";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));

    private UserMapper userMapper;
    private PasswordEncoder passwordEncoder;
    private JwtTokenProvider jwtTokenProvider;
    private SmsCodeService smsCodeService;
    private AuthService service;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        passwordEncoder = mock(PasswordEncoder.class);
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret("unit-test-jwt-secret-key-with-enough-length-123456");
        jwtProperties.setExpirationMs(60000L);
        jwtTokenProvider = new JwtTokenProvider(jwtProperties);
        WechatProperties wechatProperties = new WechatProperties();
        wechatProperties.setMock(true);
        smsCodeService = mock(SmsCodeService.class);
        service = new AuthService(userMapper, passwordEncoder, jwtTokenProvider, wechatProperties,
                new ObjectMapper(), CLOCK, smsCodeService);
    }

    private User buyer(Long id, String phone, String status) {
        return User.builder().id(id).username("wx_buyer_" + id).nickname("买家" + id).role("BUYER")
                .status(status).phone(phone).openid("openid-" + id).build();
    }

    @Test
    void newPhoneCreatesBuyerAccount() {
        when(userMapper.findBuyersByPhone(PHONE)).thenReturn(List.of());
        when(userMapper.findByUsername(anyString())).thenReturn(null);
        AtomicReference<User> inserted = new AtomicReference<>();
        when(userMapper.insert(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(50L);
            inserted.set(u);
            return 1;
        });
        when(userMapper.findById(50L)).thenAnswer(invocation -> inserted.get());

        var response = service.phoneLogin(new PhoneLoginRequest(PHONE, "123456"));

        verify(smsCodeService).consume(PHONE, "123456");
        assertNotNull(response.token());
        assertTrue(jwtTokenProvider.validateToken(response.token()));
        assertEquals(50L, response.user().id());
        assertEquals("BUYER", response.user().role());
        assertEquals("139****5678", response.user().phone());
        assertEquals("用户5678", response.user().nickname());

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User saved = captor.getValue();
        assertTrue(saved.getUsername().startsWith("web_"));
        assertTrue(saved.getUsername().length() <= 64);
        assertNull(saved.getPasswordHash());
        assertNull(saved.getOpenid());
        assertEquals(PHONE, saved.getPhone());
        assertEquals("BUYER", saved.getRole());
        assertEquals(UserStatus.ACTIVE, saved.getStatus());
        assertEquals(LocalDateTime.now(CLOCK), saved.getCreatedAt());
    }

    @Test
    void reusesExistingBuyerWithBoundPhone() {
        User existing = buyer(7L, PHONE, UserStatus.ACTIVE);
        when(userMapper.findBuyersByPhone(PHONE)).thenReturn(List.of(existing));

        var response = service.phoneLogin(new PhoneLoginRequest(PHONE, "123456"));

        verify(smsCodeService).consume(PHONE, "123456");
        assertEquals(7L, response.user().id());
        assertEquals("139****5678", response.user().phone());
        assertNotNull(response.token());
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    void skipsDeletedAndPicksSmallestActiveId() {
        User deleted = buyer(3L, PHONE, UserStatus.DELETED);
        User firstActive = buyer(5L, PHONE, UserStatus.ACTIVE);
        User secondActive = buyer(9L, PHONE, UserStatus.ACTIVE);
        when(userMapper.findBuyersByPhone(PHONE)).thenReturn(List.of(deleted, firstActive, secondActive));

        var response = service.phoneLogin(new PhoneLoginRequest(PHONE, "123456"));

        assertEquals(5L, response.user().id());
    }

    @Test
    void onlyDeletedBuyerIsRejectedAsAccountDeleted() {
        User deleted = buyer(3L, PHONE, UserStatus.DELETED);
        when(userMapper.findBuyersByPhone(PHONE)).thenReturn(List.of(deleted));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.phoneLogin(new PhoneLoginRequest(PHONE, "123456")));

        assertEquals(401, ex.getStatus().value());
        assertEquals("ACCOUNT_DELETED", ex.getCode());
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    void lockedBuyerLoginRejected() {
        User locked = buyer(8L, PHONE, UserStatus.LOCKED);
        when(userMapper.findBuyersByPhone(PHONE)).thenReturn(List.of(locked));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.phoneLogin(new PhoneLoginRequest(PHONE, "123456")));

        assertEquals(423, ex.getStatus().value());
        assertEquals("ACCOUNT_LOCKED", ex.getCode());
        assertEquals("ACCOUNT_LOCKED", ex.getCode());
    }

    @Test
    void wrongOrReusedCodeRejectedWithoutTouchingUsers() {
        doThrow(SmsCodeService.invalidCode()).when(smsCodeService).consume(PHONE, "000000");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.phoneLogin(new PhoneLoginRequest(PHONE, "000000")));

        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_SMS_CODE", ex.getCode());
        assertTrue(ex.getFieldErrors().containsKey("code"));
        verify(userMapper, never()).findBuyersByPhone(anyString());
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    void duplicateUsernameRaceFallsBackToExistingAccount() {
        User raced = buyer(11L, PHONE, UserStatus.ACTIVE);
        when(userMapper.findBuyersByPhone(PHONE)).thenReturn(List.of());
        when(userMapper.findByUsername(anyString())).thenReturn(null, raced);
        when(userMapper.insert(any(User.class))).thenThrow(new DuplicateKeyException("dup"));

        var response = service.phoneLogin(new PhoneLoginRequest(PHONE, "123456"));

        assertEquals(11L, response.user().id());
        assertNotNull(response.token());
    }

    @Test
    void sendSmsCodeDelegatesAndMapsResult() {
        when(smsCodeService.send(PHONE)).thenReturn(new SmsCodeService.SmsCodeResult(300, "123456"));
        var response = service.sendSmsCode(new SmsCodeRequest(PHONE));
        assertEquals(300, response.expiresInSeconds());
        assertEquals("123456", response.mockCode());

        when(smsCodeService.send("13800000000")).thenReturn(new SmsCodeService.SmsCodeResult(300, null));
        assertNull(service.sendSmsCode(new SmsCodeRequest("13800000000")).mockCode());
    }
}
