package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.config.WechatProperties;
import com.xiaofandianshang.mall.dto.AuthResponse;
import com.xiaofandianshang.mall.dto.LoginRequest;
import com.xiaofandianshang.mall.dto.UpdateProfileRequest;
import com.xiaofandianshang.mall.dto.UserResponse;
import com.xiaofandianshang.mall.dto.WechatLoginRequest;
import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.entity.UserStatus;
import com.xiaofandianshang.mall.repository.UserMapper;
import com.xiaofandianshang.mall.security.JwtTokenProvider;
import com.xiaofandianshang.mall.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int NICKNAME_MAX_LENGTH = 32;
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String ROLE_BUYER = "BUYER";
    private static final String INVALID_CREDENTIALS_MESSAGE = "用户名或密码错误";

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final WechatProperties wechatProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AuthResponse login(LoginRequest request) {
        String username = request.username().strip();
        User user = userMapper.findByUsername(username);
        if (user == null || user.getPasswordHash() == null
                || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw BusinessException.of(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", INVALID_CREDENTIALS_MESSAGE);
        }
        if (!ROLE_ADMIN.equals(user.getRole())) {
            throw BusinessException.of(HttpStatus.FORBIDDEN, "FORBIDDEN", "仅运营账号可登录管理后台");
        }
        return issueForExisting(user);
    }

    @Transactional
    public AuthResponse wechatLogin(WechatLoginRequest request) {
        String openid = resolveOpenid(request.code());
        User existing = userMapper.findByOpenid(openid);
        if (existing != null) {
            return issueForExisting(existing);
        }
        String hash = sha256Hex(openid);
        String username = "wx_" + hash.substring(0, 24);
        String nickname = request.nickname() != null && !request.nickname().isBlank()
                ? request.nickname()
                : "微信用户" + hash.substring(24, 28);
        User user = User.builder()
                .username(username)
                .passwordHash(null)
                .openid(openid)
                .nickname(nickname)
                .email(null)
                .role(ROLE_BUYER)
                .status(UserStatus.ACTIVE)
                .createdAt(LocalDateTime.now(clock))
                .build();
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException ex) {
            User raced = userMapper.findByOpenid(openid);
            if (raced != null) {
                return issueForExisting(raced);
            }
            throw BusinessException.of(HttpStatus.CONFLICT, "WECHAT_LOGIN_FAILED", "微信登录失败，请稍后重试");
        }
        return buildAuthResponse(userMapper.findById(user.getId()));
    }

    public UserResponse me(Long userId) {
        User user = userMapper.findById(userId);
        if (user == null) {
            throw BusinessException.of(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在");
        }
        requireKnownStatus(user.getStatus());
        return toUserResponse(user);
    }

    public UserResponse updateProfile(Long userId, UpdateProfileRequest request) {
        String nickname = request.nickname() == null ? "" : request.nickname().strip();
        if (nickname.isEmpty() || nickname.codePointCount(0, nickname.length()) > NICKNAME_MAX_LENGTH) {
            Map<String, String> errors = Map.of("nickname", "昵称长度需为 1-" + NICKNAME_MAX_LENGTH + " 个字符");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        User user = userMapper.findById(userId);
        if (user == null) {
            throw BusinessException.of(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在");
        }
        userMapper.updateNickname(userId, nickname);
        return me(userId);
    }

    @Transactional
    public void deleteAccount(Long userId) {
        User user = userMapper.findById(userId);
        if (user == null) {
            throw BusinessException.of(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在");
        }
        String status = requireKnownStatus(user.getStatus());
        if (UserStatus.DELETED.equals(status)) {
            throw BusinessException.of(HttpStatus.UNAUTHORIZED, "ACCOUNT_DELETED", "账号已注销");
        }
        if (UserStatus.LOCKED.equals(status)) {
            throw BusinessException.of(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "账号已被锁定，请联系平台管理员");
        }
        userMapper.updateStatus(userId, UserStatus.DELETED);
    }

    public static UserResponse toUserResponse(User user) {
        return new UserResponse(user.getId(), user.getUsername(), user.getNickname(),
                user.getEmail(), user.getRole(), user.getStatus(), user.getCreatedAt());
    }

    private AuthResponse issueForExisting(User user) {
        String status = requireKnownStatus(user.getStatus());
        return switch (status) {
            case UserStatus.ACTIVE -> buildAuthResponse(user);
            case UserStatus.LOCKED -> throw BusinessException.of(HttpStatus.LOCKED, "ACCOUNT_LOCKED", "账号已被锁定，请联系平台管理员");
            case UserStatus.DELETED -> throw BusinessException.of(HttpStatus.UNAUTHORIZED, "ACCOUNT_DELETED", "账号已注销");
            default -> throw internalError();
        };
    }

    private AuthResponse buildAuthResponse(User user) {
        if (user == null) {
            throw internalError();
        }
        requireKnownStatus(user.getStatus());
        String token = jwtTokenProvider.generateToken(UserPrincipal.from(user));
        return new AuthResponse(token, toUserResponse(user));
    }

    private String requireKnownStatus(String status) {
        if (!UserStatus.isKnown(status)) {
            throw internalError();
        }
        return status;
    }

    private BusinessException internalError() {
        return BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
    }

    private String resolveOpenid(String code) {
        if (wechatProperties.isMock()) {
            return "mock_" + sha256Hex(code).substring(0, 32);
        }
        String appid = wechatProperties.getAppid();
        String secret = wechatProperties.getSecret();
        if (appid == null || appid.isBlank() || secret == null || secret.isBlank()) {
            throw BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "微信登录配置缺失");
        }
        String url = "https://api.weixin.qq.com/sns/jscode2session?appid=" + encode(appid)
                + "&secret=" + encode(secret) + "&js_code=" + encode(code) + "&grant_type=authorization_code";
        try {
            HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<String> httpResponse = HttpClient.newHttpClient()
                    .send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (httpResponse.statusCode() != 200) {
                throw new IllegalStateException("HTTP " + httpResponse.statusCode());
            }
            JsonNode node = objectMapper.readTree(httpResponse.body());
            String openid = node == null ? null : node.path("openid").asText(null);
            if (openid == null || openid.isBlank()) {
                throw new IllegalStateException("openid 缺失");
            }
            return openid;
        } catch (Exception ex) {
            log.warn("微信登录换取 openid 失败: {}", ex.getClass().getSimpleName());
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "WECHAT_LOGIN_FAILED", "微信登录失败，请稍后重试");
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}
