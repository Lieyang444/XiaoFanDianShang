package com.xiaofandianshang.mall.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.entity.IdempotencyRecord;
import com.xiaofandianshang.mall.repository.IdempotencyRecordMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 写接口幂等过滤器：强制 Idempotency-Key，按 actor + 方法 + 路径 + 键 去重；
 * 同键同指纹重放首次 2xx 响应，不同指纹返回 409 IDEMPOTENCY_KEY_REUSED，处理中返回 409 IDEMPOTENCY_IN_PROGRESS。
 */
@Component
@RequiredArgsConstructor
public class IdempotencyFilter {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyFilter.class);
    private static final String HEADER = "Idempotency-Key";
    private static final Pattern KEY_PATTERN = Pattern.compile("^[A-Za-z0-9._:-]{8,128}$");
    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> EXCLUDED_PATHS = Set.of(
            "/api/auth/login", "/api/auth/wechat-login", "/api/auth/sms-code", "/api/auth/phone-login",
            "/api/payments/wechat/notify");
    private static final long RETENTION_HOURS = 24;

    private final IdempotencyRecordMapper recordMapper;
    private final ApiErrorWriter errorWriter;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public void filter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        String method = request.getMethod().toUpperCase();
        if (!WRITE_METHODS.contains(method) || !path.startsWith("/api/") || EXCLUDED_PATHS.contains(path)) {
            chain.doFilter(request, response);
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            chain.doFilter(request, response);
            return;
        }
        String key = request.getHeader(HEADER);
        if (key == null || key.isBlank()) {
            errorWriter.write(response, HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED", "缺少 Idempotency-Key 请求头");
            return;
        }
        key = key.trim();
        if (!KEY_PATTERN.matcher(key).matches()) {
            errorWriter.write(response, HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key 需为 8-128 位字母、数字或 . _ : -");
            return;
        }

        boolean multipart = isMultipart(request);
        byte[] requestBody = multipart
                ? multipartFingerprintData(request)
                : readBody(request);
        String routeKey = path;
        String actorType = "ADMIN".equals(principal.getRole()) ? "ADMIN" : "BUYER";
        Long actorId = principal.getId();
        String requestHash = fingerprint(method, path, request.getQueryString(), requestBody);
        LocalDateTime now = LocalDateTime.now(clock);

        IdempotencyRecord existing = recordMapper.findByScope(actorType, actorId, method, routeKey, key);
        if (existing != null && existing.getExpiresAt() != null && existing.getExpiresAt().isBefore(now)) {
            recordMapper.deleteById(existing.getId());
            existing = null;
        }
        Long recordId;
        if (existing != null) {
            IdempotencyRecord result = resolveExisting(existing, requestHash, response);
            if (result != null) {
                return;
            }
            // 过期记录已在上面删除；不应到达
            errorWriter.write(response, HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "相同幂等键请求正在处理中");
            return;
        }
        IdempotencyRecord record = IdempotencyRecord.builder()
                .actorType(actorType)
                .actorId(actorId)
                .method(method)
                .routeKey(routeKey)
                .idempotencyKey(key)
                .requestHash(requestHash)
                .responseStatus(0)
                .responseBody("")
                .expiresAt(now.plusHours(RETENTION_HOURS))
                .build();
        try {
            recordMapper.insert(record);
            recordId = record.getId();
        } catch (DuplicateKeyException ex) {
            // 并发：另一请求先插入占位记录
            IdempotencyRecord concurrent = recordMapper.findByScope(actorType, actorId, method, routeKey, key);
            if (concurrent == null) {
                errorWriter.write(response, HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "相同幂等键请求正在处理中");
                return;
            }
            if (!concurrent.getRequestHash().equals(requestHash)) {
                errorWriter.write(response, HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "相同的幂等键被用于不同的请求");
                return;
            }
            if (concurrent.getResponseStatus() != null && concurrent.getResponseStatus() > 0) {
                replay(response, concurrent.getResponseStatus(), concurrent.getResponseBody());
            } else {
                errorWriter.write(response, HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "相同幂等键请求正在处理中");
            }
            return;
        }

        HttpServletRequest chainRequest = multipart ? request : new CachedBodyRequest(request, requestBody);
        CachedBodyResponse cachedResponse = new CachedBodyResponse(response);
        try {
            chain.doFilter(chainRequest, cachedResponse);
        } catch (IOException | ServletException | RuntimeException ex) {
            recordMapper.deleteById(recordId);
            throw ex;
        }
        int status = cachedResponse.getStatus();
        byte[] body = cachedResponse.getBody();
        if (status >= 200 && status < 300) {
            recordMapper.markCompleted(recordId, status, new String(body, StandardCharsets.UTF_8));
            response.setStatus(status);
            writeBody(response, body);
        } else {
            recordMapper.deleteById(recordId);
            response.setStatus(status);
            writeBody(response, body);
        }
    }

    /**
     * @return non-null 表示已写出重放响应并应结束；null 表示可继续（调用方处理冲突）。
     */
    private IdempotencyRecord resolveExisting(IdempotencyRecord existing, String requestHash,
                                              HttpServletResponse response) throws IOException {
        if (!existing.getRequestHash().equals(requestHash)) {
            errorWriter.write(response, HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_REUSED", "相同的幂等键被用于不同的请求");
            return existing;
        }
        if (existing.getResponseStatus() != null && existing.getResponseStatus() > 0) {
            replay(response, existing.getResponseStatus(), existing.getResponseBody());
        } else {
            errorWriter.write(response, HttpStatus.CONFLICT, "IDEMPOTENCY_IN_PROGRESS", "相同幂等键请求正在处理中");
        }
        return existing;
    }

    private void replay(HttpServletResponse response, int status, String body) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.getWriter().write(body == null ? "" : body);
        response.flushBuffer();
    }

    private void writeBody(HttpServletResponse response, byte[] body) throws IOException {
        if (body.length == 0) {
            return;
        }
        response.getOutputStream().write(body);
        response.flushBuffer();
    }

    private boolean isMultipart(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null && contentType.toLowerCase(java.util.Locale.ROOT).startsWith("multipart/");
    }

    /**
     * multipart 请求不能提前消费输入流（否则容器无法解析文件部分），
     * 以长度与 Content-Type 参与指纹，并原样透传请求给下游解析。
     */
    private byte[] multipartFingerprintData(HttpServletRequest request) {
        String seed = "multipart:" + request.getContentLengthLong() + ":" + request.getContentType();
        return seed.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] readBody(HttpServletRequest request) throws IOException {
        try (InputStream in = request.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() > 4 * 1024 * 1024) {
                    break;
                }
            }
            return out.toByteArray();
        }
    }

    private String fingerprint(String method, String path, String query, byte[] body) {
        String seed = method + "\n" + path + "\n" + (query == null ? "" : query) + "\n"
                + sha256Hex(body);
        return sha256Hex(seed.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        private CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream stream = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return stream.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    // 同步读取即可
                }

                @Override
                public int read() {
                    return stream.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }

    private static final class CachedBodyResponse extends HttpServletResponseWrapper {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private ServletOutputStream outputStream;
        private PrintWriter writer;

        private CachedBodyResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public ServletOutputStream getOutputStream() {
            if (outputStream == null) {
                outputStream = new ServletOutputStream() {
                    @Override
                    public boolean isReady() {
                        return true;
                    }

                    @Override
                    public void setWriteListener(WriteListener writeListener) {
                        // 同步写出即可
                    }

                    @Override
                    public void write(int b) {
                        buffer.write(b);
                    }
                };
            }
            return outputStream;
        }

        @Override
        public PrintWriter getWriter() {
            if (writer == null) {
                writer = new PrintWriter(new OutputStreamWriter(buffer, StandardCharsets.UTF_8), true);
            }
            return writer;
        }

        @Override
        public void flushBuffer() {
            if (writer != null) {
                writer.flush();
            }
        }

        private byte[] getBody() {
            if (writer != null) {
                writer.flush();
            }
            return buffer.toByteArray();
        }
    }
}
