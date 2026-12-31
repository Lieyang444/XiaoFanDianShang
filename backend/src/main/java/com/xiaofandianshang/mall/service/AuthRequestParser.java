package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xiaofandianshang.mall.dto.LoginRequest;
import com.xiaofandianshang.mall.dto.PhoneLoginRequest;
import com.xiaofandianshang.mall.dto.SmsCodeRequest;
import com.xiaofandianshang.mall.dto.UpdateProfileRequest;
import com.xiaofandianshang.mall.dto.WechatLoginRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Auth 模块严格请求体解析：媒体类型、编码、体积上限、UTF-8、JSON 结构、未知字段与字段校验。
 * 判定失败统一抛出带 code/fieldErrors 的 BusinessException。
 */
@Component
public class AuthRequestParser {

    private static final int MAX_BODY_BYTES = 16384;
    private static final int MAX_DEPTH = 32;
    private static final int MAX_FIELD_ERRORS = 20;
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_]{3,32}$");
    private static final Set<String> SAFE_FIELD_NAMES = Set.of("__proto__", "prototype", "constructor");

    private final ObjectMapper mapper;

    public AuthRequestParser() {
        this.mapper = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                .build();
    }

    public LoginRequest parseLogin(HttpServletRequest request) {
        ObjectNode body = readObject(request);
        Map<String, String> errors = new LinkedHashMap<>();
        Set<String> allowed = Set.of("username", "password");

        String username = null;
        JsonNode userNode = body.get("username");
        if (userNode == null || userNode.isNull()) {
            putError(errors, "username", "用户名不能为空");
        } else if (!userNode.isTextual()) {
            putError(errors, "username", "用户名必须为字符串");
        } else {
            username = userNode.textValue().strip();
            if (username.isEmpty()) {
                putError(errors, "username", "用户名不能为空");
            }
        }

        String password = null;
        JsonNode passwordNode = body.get("password");
        if (passwordNode == null || passwordNode.isNull()) {
            putError(errors, "password", "密码不能为空");
        } else if (!passwordNode.isTextual()) {
            putError(errors, "password", "密码必须为字符串");
        } else {
            password = passwordNode.textValue();
            if (password.isEmpty()) {
                putError(errors, "password", "密码不能为空");
            }
        }

        collectUnknownFields(body, allowed, errors);
        throwIfErrors(errors);
        return new LoginRequest(username, password);
    }

    public WechatLoginRequest parseWechatLogin(HttpServletRequest request) {
        ObjectNode body = readObject(request);
        Map<String, String> errors = new LinkedHashMap<>();
        Set<String> allowed = Set.of("code", "nickname", "avatarUrl");

        String code = null;
        JsonNode codeNode = body.get("code");
        if (codeNode == null || codeNode.isNull()) {
            putError(errors, "code", "登录 code 不能为空");
        } else if (!codeNode.isTextual()) {
            putError(errors, "code", "登录 code 必须为字符串");
        } else {
            code = codeNode.textValue().strip();
            if (code.isEmpty() || code.length() > 128) {
                putError(errors, "code", "登录 code 长度需为 1-128 个字符");
            }
        }

        String nickname = null;
        JsonNode nicknameNode = body.get("nickname");
        if (nicknameNode != null && !nicknameNode.isNull()) {
            if (!nicknameNode.isTextual()) {
                putError(errors, "nickname", "昵称必须为字符串");
            } else {
                String stripped = nicknameNode.textValue().strip();
                if (!stripped.isEmpty()) {
                    if (stripped.codePointCount(0, stripped.length()) > 32) {
                        putError(errors, "nickname", "昵称长度不能超过 32 个字符");
                    } else {
                        nickname = stripped;
                    }
                }
            }
        }

        String avatarUrl = null;
        JsonNode avatarNode = body.get("avatarUrl");
        if (avatarNode != null && !avatarNode.isNull()) {
            if (!avatarNode.isTextual()) {
                putError(errors, "avatarUrl", "头像地址必须为字符串");
            } else {
                String stripped = avatarNode.textValue().strip();
                if (!stripped.isEmpty()) {
                    if (!AuthService.isValidAvatarUrl(stripped)) {
                        putError(errors, "avatarUrl", "头像地址格式不正确");
                    } else {
                        avatarUrl = stripped;
                    }
                }
            }
        }

        collectUnknownFields(body, allowed, errors);
        throwIfErrors(errors);
        return new WechatLoginRequest(code, nickname, avatarUrl);
    }

    public SmsCodeRequest parseSmsCode(HttpServletRequest request) {
        ObjectNode body = readObject(request);
        Map<String, String> errors = new LinkedHashMap<>();
        Set<String> allowed = Set.of("phone");

        String phone = parsePhoneField(body, errors);
        collectUnknownFields(body, allowed, errors);
        throwIfErrors(errors);
        return new SmsCodeRequest(phone);
    }

    public PhoneLoginRequest parsePhoneLogin(HttpServletRequest request) {
        ObjectNode body = readObject(request);
        Map<String, String> errors = new LinkedHashMap<>();
        Set<String> allowed = Set.of("phone", "code");

        String phone = parsePhoneField(body, errors);

        String code = null;
        JsonNode codeNode = body.get("code");
        if (codeNode == null || codeNode.isNull()) {
            putError(errors, "code", "验证码不能为空");
        } else if (!codeNode.isTextual()) {
            putError(errors, "code", "验证码必须为字符串");
        } else {
            String stripped = codeNode.textValue().strip();
            if (stripped.isEmpty()) {
                putError(errors, "code", "验证码不能为空");
            } else if (stripped.length() != 6 || !stripped.chars().allMatch(Character::isDigit)) {
                putError(errors, "code", "验证码为 6 位数字");
            } else {
                code = stripped;
            }
        }

        collectUnknownFields(body, allowed, errors);
        throwIfErrors(errors);
        return new PhoneLoginRequest(phone, code);
    }

    private String parsePhoneField(ObjectNode body, Map<String, String> errors) {
        JsonNode phoneNode = body.get("phone");
        if (phoneNode == null || phoneNode.isNull()) {
            putError(errors, "phone", "手机号不能为空");
            return null;
        }
        if (!phoneNode.isTextual()) {
            putError(errors, "phone", "手机号必须为字符串");
            return null;
        }
        String normalized = PhoneUtils.normalize(phoneNode.textValue());
        if (normalized == null) {
            putError(errors, "phone", SmsCodeService.INVALID_PHONE_MESSAGE);
            return null;
        }
        return normalized;
    }

    public UpdateProfileRequest parseUpdateProfile(HttpServletRequest request) {
        ObjectNode body = readObject(request);
        Map<String, String> errors = new LinkedHashMap<>();
        Set<String> allowed = Set.of("nickname", "avatarUrl", "phone");

        boolean nicknameProvided = body.has("nickname");
        boolean avatarProvided = body.has("avatarUrl");
        boolean phoneProvided = body.has("phone");
        if (!nicknameProvided && !avatarProvided && !phoneProvided) {
            putError(errors, "_request", "至少提供一个可更新字段");
        }

        String nickname = null;
        if (nicknameProvided) {
            JsonNode nicknameNode = body.get("nickname");
            if (nicknameNode == null || nicknameNode.isNull()) {
                putError(errors, "nickname", "昵称不能为空");
            } else if (!nicknameNode.isTextual()) {
                putError(errors, "nickname", "昵称必须为字符串");
            } else {
                String stripped = nicknameNode.textValue().strip();
                int length = stripped.codePointCount(0, stripped.length());
                if (length < 1 || length > 32) {
                    putError(errors, "nickname", "昵称长度需为 1-32 个字符");
                } else {
                    nickname = stripped;
                }
            }
        }

        String avatarUrl = null;
        if (avatarProvided) {
            JsonNode avatarNode = body.get("avatarUrl");
            if (avatarNode == null || avatarNode.isNull()) {
                avatarUrl = null;
            } else if (!avatarNode.isTextual()) {
                putError(errors, "avatarUrl", "头像地址必须为字符串或 null");
            } else {
                String stripped = avatarNode.textValue().strip();
                if (stripped.isEmpty()) {
                    avatarUrl = null;
                } else if (!AuthService.isValidAvatarUrl(stripped)) {
                    putError(errors, "avatarUrl", "头像地址格式不正确");
                } else {
                    avatarUrl = stripped;
                }
            }
        }

        String phone = null;
        if (phoneProvided) {
            JsonNode phoneNode = body.get("phone");
            if (phoneNode == null || phoneNode.isNull()) {
                putError(errors, "phone", "手机号不能为空");
            } else if (!phoneNode.isTextual()) {
                putError(errors, "phone", "手机号必须为字符串");
            } else {
                String normalized = PhoneUtils.normalize(phoneNode.textValue());
                if (normalized == null) {
                    putError(errors, "phone", "请输入正确的 11 位手机号");
                } else {
                    phone = normalized;
                }
            }
        }

        collectUnknownFields(body, allowed, errors);
        throwIfErrors(errors);
        return new UpdateProfileRequest(nickname, avatarUrl, phone, avatarProvided);
    }

    public String parseAdminUserStatus(HttpServletRequest request) {
        ObjectNode body = readObject(request);
        Map<String, String> errors = new LinkedHashMap<>();
        Set<String> allowed = Set.of("status");

        String status = null;
        JsonNode statusNode = body.get("status");
        if (statusNode == null || statusNode.isNull()) {
            putError(errors, "status", "状态值只能为 active 或 locked");
        } else if (!statusNode.isTextual()) {
            putError(errors, "status", "状态值只能为 active 或 locked");
        } else {
            String value = statusNode.textValue();
            if ("active".equals(value) || "locked".equals(value)) {
                status = value;
            } else {
                putError(errors, "status", "状态值只能为 active 或 locked");
            }
        }

        collectUnknownFields(body, allowed, errors);
        throwIfErrors(errors);
        return status;
    }

    private ObjectNode readObject(HttpServletRequest request) {
        checkContentEncoding(request);
        checkContentType(request.getContentType());

        String contentLengthHeader = request.getHeader("Content-Length");
        if (contentLengthHeader != null) {
            try {
                long declared = Long.parseLong(contentLengthHeader.trim());
                if (declared > MAX_BODY_BYTES) {
                    throw BusinessException.of(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "请求体过大");
                }
            } catch (NumberFormatException ignored) {
                // 非法长度交由流式读取上限处理
            }
        }

        byte[] bytes = readBodyBytes(request);
        String text = decodeUtf8(bytes);
        if (text.startsWith("\uFEFF")) {
            throw invalidBody();
        }
        if (text.isBlank()) {
            throw invalidBody();
        }
        JsonNode node;
        try {
            node = mapper.readTree(text);
        } catch (JsonProcessingException ex) {
            throw invalidBody();
        }
        if (node == null || !node.isObject()) {
            throw invalidBody();
        }
        if (depth(node, 0) > MAX_DEPTH) {
            throw invalidBody();
        }
        return (ObjectNode) node;
    }

    private void checkContentEncoding(HttpServletRequest request) {
        String encoding = request.getHeader("Content-Encoding");
        if (encoding != null && !encoding.trim().isEmpty() && !"identity".equalsIgnoreCase(encoding.trim())) {
            throw BusinessException.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "不支持的 Content-Encoding");
        }
    }

    private void checkContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw BusinessException.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "不支持的媒体类型");
        }
        String[] parts = contentType.split(";", -1);
        if (!"application/json".equalsIgnoreCase(parts[0].trim())) {
            throw BusinessException.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "不支持的媒体类型");
        }
        boolean charsetSeen = false;
        for (int i = 1; i < parts.length; i++) {
            String param = parts[i].trim();
            if (param.isEmpty()) {
                throw BusinessException.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "不支持的媒体类型");
            }
            int eq = param.indexOf('=');
            if (eq <= 0) {
                throw BusinessException.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "不支持的媒体类型");
            }
            String name = param.substring(0, eq).trim();
            String value = param.substring(eq + 1).trim();
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            if (!"charset".equalsIgnoreCase(name) || charsetSeen || !"utf-8".equalsIgnoreCase(value)) {
                throw BusinessException.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "不支持的媒体类型");
            }
            charsetSeen = true;
        }
    }

    private byte[] readBodyBytes(HttpServletRequest request) {
        try (InputStream in = request.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BODY_BYTES) {
                    throw BusinessException.of(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "请求体过大");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (IOException ex) {
            throw invalidBody();
        }
    }

    private String decodeUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw invalidBody();
        }
    }

    private int depth(JsonNode node, int current) {
        if (current > MAX_DEPTH) {
            return current;
        }
        int max = current;
        if (node.isObject()) {
            var iterator = node.fields();
            while (iterator.hasNext()) {
                max = Math.max(max, depth(iterator.next().getValue(), current + 1));
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                max = Math.max(max, depth(child, current + 1));
            }
        }
        return max;
    }

    private void collectUnknownFields(ObjectNode body, Set<String> allowed, Map<String, String> errors) {
        var names = body.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            if (!allowed.contains(name)) {
                putError(errors, name, "不支持的字段");
            }
        }
    }

    private void putError(Map<String, String> errors, String field, String message) {
        if (errors.size() >= MAX_FIELD_ERRORS) {
            return;
        }
        String key = field.matches("^[A-Za-z_][A-Za-z0-9_]{0,63}$") && !SAFE_FIELD_NAMES.contains(field)
                ? field
                : "_request";
        errors.putIfAbsent(key, message);
    }

    private void throwIfErrors(Map<String, String> errors) {
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
    }

    private BusinessException invalidBody() {
        Map<String, String> errors = new LinkedHashMap<>();
        errors.put("_request", "请求体格式错误");
        return BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求体格式错误", errors);
    }
}
