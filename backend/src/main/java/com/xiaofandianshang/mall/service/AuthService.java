package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.config.WechatProperties;
import com.xiaofandianshang.mall.dto.AuthResponse;
import com.xiaofandianshang.mall.dto.LoginRequest;
import com.xiaofandianshang.mall.dto.PhoneLoginRequest;
import com.xiaofandianshang.mall.dto.SmsCodeRequest;
import com.xiaofandianshang.mall.dto.SmsCodeResponse;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int NICKNAME_MAX_LENGTH = 32;
    private static final int AVATAR_URL_MAX_LENGTH = 512;
    private static final String ROLE_ADMIN = "ADMIN";
    private static final String ROLE_BUYER = "BUYER";
    private static final String INVALID_CREDENTIALS_MESSAGE = "用户名或密码错误";
    private static final Pattern AVATAR_NAME_PATTERN = Pattern.compile("^[a-f0-9-]+\\.(jpg|jpeg|png|webp)$");

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final WechatProperties wechatProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final SmsCodeService smsCodeService;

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

    public SmsCodeResponse sendSmsCode(SmsCodeRequest request) {
        SmsCodeService.SmsCodeResult result = smsCodeService.send(request.phone());
        return new SmsCodeResponse(result.expiresInSeconds(), result.mockCode());
    }

    /**
     * 买家手机号验证码登录：校验并消费验证码后按手机号解析买家账号。
     * 复用 id 最小的非注销 BUYER；仅存在已注销账号时返回 401 ACCOUNT_DELETED；无账号时自动建档。
     */
    @Transactional
    public AuthResponse phoneLogin(PhoneLoginRequest request) {
        String phone = request.phone();
        smsCodeService.consume(phone, request.code());
        List<User> buyers = userMapper.findBuyersByPhone(phone);
        if (buyers != null && !buyers.isEmpty()) {
            User deleted = null;
            for (User candidate : buyers) {
                if (!UserStatus.DELETED.equals(candidate.getStatus())) {
                    return issueForExisting(candidate);
                }
                if (deleted == null) {
                    deleted = candidate;
                }
            }
            return issueForExisting(deleted);
        }
        String username = "web_" + sha256Hex(phone).substring(0, 24);
        User existingByUsername = userMapper.findByUsername(username);
        if (existingByUsername != null && ROLE_BUYER.equals(existingByUsername.getRole())) {
            return issueForExisting(existingByUsername);
        }
        String lastFour = phone.length() >= 4 ? phone.substring(phone.length() - 4) : phone;
        User user = User.builder()
                .username(username)
                .passwordHash(null)
                .openid(null)
                .nickname("用户" + lastFour)
                .email(null)
                .avatarUrl(null)
                .phone(phone)
                .role(ROLE_BUYER)
                .status(UserStatus.ACTIVE)
                .createdAt(LocalDateTime.now(clock))
                .build();
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException ex) {
            User raced = userMapper.findByUsername(username);
            if (raced != null) {
                return issueForExisting(raced);
            }
            throw BusinessException.of(HttpStatus.CONFLICT, "PHONE_LOGIN_FAILED", "登录失败，请稍后重试");
        }
        User saved = userMapper.findById(user.getId());
        return buildAuthResponse(saved != null ? saved : user);
    }

    @Transactional
    public AuthResponse wechatLogin(WechatLoginRequest request) {
        String openid = resolveOpenid(request.code());
        User existing = userMapper.findByOpenid(openid);
        if (existing != null) {
            return issueForExistingWithProfileUpdate(existing, request);
        }
        String hash = sha256Hex(openid);
        String username = "wx_" + hash.substring(0, 24);
        String nickname = request.nickname() != null && !request.nickname().isBlank()
                ? request.nickname()
                : "微信用户" + hash.substring(24, 28);
        String avatarUrl = request.avatarUrl() != null && !request.avatarUrl().isBlank()
                ? request.avatarUrl()
                : null;
        User user = User.builder()
                .username(username)
                .passwordHash(null)
                .openid(openid)
                .nickname(nickname)
                .email(null)
                .avatarUrl(avatarUrl)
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

    @Transactional
    public UserResponse updateProfile(Long userId, UpdateProfileRequest request) {
        boolean nicknameProvided = request.nickname() != null;
        boolean avatarProvided = request.avatarUrlProvided();
        boolean phoneProvided = request.phone() != null;
        if (!nicknameProvided && !avatarProvided && !phoneProvided) {
            Map<String, String> errors = new LinkedHashMap<>();
            errors.put("_request", "至少提供一个可更新字段");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        Map<String, String> errors = new LinkedHashMap<>();
        String nickname = null;
        if (nicknameProvided) {
            nickname = request.nickname().strip();
            int length = nickname.codePointCount(0, nickname.length());
            if (length < 1 || length > NICKNAME_MAX_LENGTH) {
                errors.put("nickname", "昵称长度需为 1-" + NICKNAME_MAX_LENGTH + " 个字符");
            }
        }
        String avatarUrl = null;
        if (avatarProvided) {
            String raw = request.avatarUrl();
            if (raw != null && !raw.isBlank()) {
                String stripped = raw.strip();
                if (!isValidAvatarUrl(stripped)) {
                    errors.put("avatarUrl", "头像地址格式不正确");
                } else {
                    avatarUrl = stripped;
                }
            }
        }
        String phone = null;
        if (phoneProvided) {
            phone = PhoneUtils.normalize(request.phone());
            if (phone == null) {
                errors.put("phone", "请输入正确的 11 位手机号");
            }
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        User user = userMapper.findById(userId);
        if (user == null) {
            throw BusinessException.of(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在");
        }
        if (nicknameProvided) {
            userMapper.updateNickname(userId, nickname);
        }
        if (avatarProvided) {
            userMapper.updateAvatar(userId, avatarUrl);
        }
        if (phoneProvided) {
            userMapper.updatePhone(userId, phone);
        }
        return me(userId);
    }

    @Transactional
    public UserResponse updateAvatarUrl(Long userId, String avatarUrl) {
        User user = userMapper.findById(userId);
        if (user == null) {
            throw BusinessException.of(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在");
        }
        requireKnownStatus(user.getStatus());
        userMapper.updateAvatar(userId, avatarUrl);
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
                user.getEmail(), user.getRole(), user.getStatus(), user.getCreatedAt(),
                user.getAvatarUrl(), PhoneUtils.maskPhone(user.getPhone()));
    }

    static boolean isValidAvatarUrl(String value) {
        if (value == null) {
            return false;
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty() || trimmed.length() > AVATAR_URL_MAX_LENGTH) {
            return false;
        }
        if (trimmed.startsWith(AvatarStorageService.PUBLIC_PREFIX)) {
            String name = trimmed.substring(AvatarStorageService.PUBLIC_PREFIX.length());
            return AVATAR_NAME_PATTERN.matcher(name).matches();
        }
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme();
            if (scheme == null) {
                return false;
            }
            String lower = scheme.toLowerCase();
            if (!"http".equals(lower) && !"https".equals(lower)) {
                return false;
            }
            String host = uri.getHost();
            return host != null && !host.isBlank();
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private AuthResponse issueForExistingWithProfileUpdate(User existing, WechatLoginRequest request) {
        String status = requireKnownStatus(existing.getStatus());
        if (UserStatus.ACTIVE.equals(status)) {
            boolean changed = false;
            if (request.nickname() != null && !request.nickname().isBlank()) {
                String nickname = request.nickname().strip();
                if (nickname.codePointCount(0, nickname.length()) <= NICKNAME_MAX_LENGTH) {
                    userMapper.updateNickname(existing.getId(), nickname);
                    changed = true;
                }
            }
            if (request.avatarUrl() != null && !request.avatarUrl().isBlank()) {
                userMapper.updateAvatar(existing.getId(), request.avatarUrl());
                changed = true;
            }
            if (changed) {
                User refreshed = userMapper.findById(existing.getId());
                if (refreshed != null) {
                    existing = refreshed;
                }
            }
        }
        return issueForExisting(existing);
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
        try {
            String body = requestWechatSession(appid, secret, code);
            JsonNode node = body == null ? null : objectMapper.readTree(body);
            if (node == null || node.isNull()) {
                throw new IllegalStateException("响应为空");
            }
            int errcode = node.path("errcode").asInt(0);
            if (errcode != 0) {
                throw new IllegalStateException("errcode=" + errcode);
            }
            String openid = node.path("openid").asText(null);
            if (openid == null || openid.isBlank()) {
                throw new IllegalStateException("openid 缺失");
            }
            return openid;
        } catch (Exception ex) {
            log.warn("微信登录换取 openid 失败: {}", ex.getClass().getSimpleName());
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "WECHAT_LOGIN_FAILED", "微信登录失败，请稍后重试");
        }
    }

    /**
     * 调用微信 jscode2session 并返回响应体文本；不记录 code/session_key。
     */
    protected String requestWechatSession(String appid, String secret, String code) throws Exception {
        String url = "https://api.weixin.qq.com/sns/jscode2session?appid=" + encode(appid)
                + "&secret=" + encode(secret) + "&js_code=" + encode(code) + "&grant_type=authorization_code";
        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        HttpResponse<String> httpResponse = HttpClient.newHttpClient()
                .send(httpRequest, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (httpResponse.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + httpResponse.statusCode());
        }
        return httpResponse.body();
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
