package com.xiaofandianshang.mall.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.entity.IdempotencyRecord;
import com.xiaofandianshang.mall.repository.IdempotencyRecordMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IdempotencyFilterTest {

    private IdempotencyRecordMapper recordMapper;
    private IdempotencyFilter filter;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        recordMapper = mock(IdempotencyRecordMapper.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
        filter = new IdempotencyFilter(recordMapper, new ApiErrorWriter(objectMapper), objectMapper, clock);
        UserPrincipal principal = new UserPrincipal(1L, "wx_buyer", null, "买家", "BUYER");
        var auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private MockHttpServletRequest request(String body, String key) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        if (key != null) {
            request.addHeader("Idempotency-Key", key);
        }
        return request;
    }

    private MockHttpServletResponse run(MockHttpServletRequest request, FilterChain chain) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.filter(request, response, chain);
        return response;
    }

    @Test
    void missingOrInvalidKeyRejected() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = (req, res) -> calls.incrementAndGet();

        MockHttpServletResponse missing = run(request("{\"productId\":1}", null), chain);
        assertEquals(400, missing.getStatus());
        assertEquals("IDEMPOTENCY_KEY_REQUIRED",
                objectMapper.readTree(missing.getContentAsString()).path("error").path("code").asText());

        MockHttpServletResponse invalid = run(request("{\"productId\":1}", "short"), chain);
        assertEquals(400, invalid.getStatus());
        assertEquals("INVALID_IDEMPOTENCY_KEY",
                objectMapper.readTree(invalid.getContentAsString()).path("error").path("code").asText());
        assertEquals(0, calls.get());
    }

    @Test
    void reviewImageUploadRequiresIdempotencyKey() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = (req, res) -> calls.incrementAndGet();
        MockHttpServletRequest upload = new MockHttpServletRequest("POST", "/api/reviews/images");
        upload.setContentType("multipart/form-data; boundary=----x");

        MockHttpServletResponse response = run(upload, chain);
        assertEquals(400, response.getStatus());
        assertEquals("IDEMPOTENCY_KEY_REQUIRED",
                objectMapper.readTree(response.getContentAsString()).path("error").path("code").asText());
        assertEquals(0, calls.get());
    }

    @Test
    void authenticatedWriteCachesSuccessAndReplaysSameResponse() throws Exception {
        IdempotencyRecord placeholder = IdempotencyRecord.builder().id(1L).actorType("BUYER").actorId(1L)
                .method("POST").routeKey("/api/orders").idempotencyKey("order-key-1")
                .requestHash("hash").responseStatus(0).responseBody("").build();
        IdempotencyRecord saved = new IdempotencyRecord();
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = (req, res) -> {
            calls.incrementAndGet();
            ((jakarta.servlet.http.HttpServletResponse) res).setStatus(201);
            res.setContentType("application/json");
            res.getWriter().write("{\"orderNo\":\"ORD1\"}");
        };
        when(recordMapper.findByScope("BUYER", 1L, "POST", "/api/orders", "order-key-1"))
                .thenReturn(null);
        when(recordMapper.insert(any(IdempotencyRecord.class))).thenAnswer(inv -> {
            IdempotencyRecord r = inv.getArgument(0);
            r.setId(1L);
            // 模拟截获并保存
            org.springframework.beans.BeanUtils.copyProperties(r, saved);
            return 1;
        });

        MockHttpServletResponse first = run(request("{\"addressId\":1,\"productId\":7,\"quantity\":2}", "order-key-1"), chain);
        assertEquals(201, first.getStatus());
        assertEquals("{\"orderNo\":\"ORD1\"}", first.getContentAsString());
        assertEquals(1, calls.get());
        ArgumentCaptor<IdempotencyRecord> captor = ArgumentCaptor.forClass(IdempotencyRecord.class);
        verify(recordMapper).insert(captor.capture());
        String requestHash = captor.getValue().getRequestHash();
        verify(recordMapper).markCompleted(eq(1L), eq(201), eq("{\"orderNo\":\"ORD1\"}"));

        IdempotencyRecord completed = IdempotencyRecord.builder().id(2L).actorType("BUYER").actorId(1L)
                .method("POST").routeKey("/api/orders").idempotencyKey("order-key-2")
                .requestHash(requestHash).responseStatus(201).responseBody("{\"orderNo\":\"ORD1\"}").build();
        when(recordMapper.findByScope("BUYER", 1L, "POST", "/api/orders", "order-key-2"))
                .thenReturn(completed);

        MockHttpServletResponse replay = run(request("{\"addressId\":1,\"productId\":7,\"quantity\":2}", "order-key-2"), chain);
        assertEquals(201, replay.getStatus());
        assertEquals("{\"orderNo\":\"ORD1\"}", replay.getContentAsString());
        assertEquals(1, calls.get());
    }

    @Test
    void sameKeyDifferentBodyReturnsConflict() throws Exception {
        IdempotencyRecord existing = IdempotencyRecord.builder().id(2L).actorType("BUYER").actorId(1L)
                .method("POST").routeKey("/api/orders").idempotencyKey("order-key-1")
                .requestHash("another-hash").responseStatus(201).responseBody("{\"orderNo\":\"ORD1\"}").build();
        when(recordMapper.findByScope(anyString(), anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(existing);
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = (req, res) -> calls.incrementAndGet();

        MockHttpServletResponse response = run(request("{\"addressId\":1,\"productId\":7,\"quantity\":1}", "order-key-1"), chain);
        assertEquals(409, response.getStatus());
        assertEquals("IDEMPOTENCY_KEY_REUSED",
                objectMapper.readTree(response.getContentAsString()).path("error").path("code").asText());
        assertEquals(0, calls.get());
    }

    @Test
    void inProgressKeyReturnsConflict() throws Exception {
        String body = "{\"addressId\":1}";
        String existingHash = fingerprint("POST", "/api/orders", "", body);
        IdempotencyRecord existing = IdempotencyRecord.builder().id(3L).actorType("BUYER").actorId(1L)
                .method("POST").routeKey("/api/orders").idempotencyKey("k")
                .requestHash(existingHash).responseStatus(0).responseBody("").build();
        when(recordMapper.findByScope(anyString(), anyLong(), anyString(), anyString(), anyString()))
                .thenReturn(existing);
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = (req, res) -> calls.incrementAndGet();

        MockHttpServletResponse response = run(request(body, "order-key-9"), chain);
        assertEquals(409, response.getStatus());
        assertEquals("IDEMPOTENCY_IN_PROGRESS",
                objectMapper.readTree(response.getContentAsString()).path("error").path("code").asText());
        assertEquals(0, calls.get());
    }

    @Test
    void nonWriteAndUnauthenticatedRequestsPassThrough() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = (req, res) -> calls.incrementAndGet();
        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/orders");
        run(get, chain);
        assertEquals(1, calls.get());

        SecurityContextHolder.clearContext();
        run(request("{\"productId\":1}", null), chain);
        assertEquals(2, calls.get());
    }

    @Test
    void smsCodeAndPhoneLoginAreExcludedFromIdempotency() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FilterChain chain = (req, res) -> calls.incrementAndGet();
        for (String path : List.of("/api/auth/sms-code", "/api/auth/phone-login")) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", path);
            req.setContentType("application/json");
            req.setContent("{\"phone\":\"13800000000\"}".getBytes(StandardCharsets.UTF_8));
            MockHttpServletResponse response = run(req, chain);
            assertEquals(200, response.getStatus());
        }
        assertEquals(2, calls.get());
        verify(recordMapper, never()).insert(any(IdempotencyRecord.class));
    }

    @Test
    void failedRequestReleasesKeyForRetry() throws Exception {
        when(recordMapper.findByScope(anyString(), anyLong(), anyString(), anyString(), anyString())).thenReturn(null);
        when(recordMapper.insert(any(IdempotencyRecord.class))).thenAnswer(inv -> {
            IdempotencyRecord r = inv.getArgument(0);
            r.setId(4L);
            return 1;
        });
        FilterChain failing = (req, res) -> {
            ((jakarta.servlet.http.HttpServletResponse) res).setStatus(400);
            res.setContentType("application/json");
            res.getWriter().write("{\"error\":{\"code\":\"INVALID_REQUEST\"}}");
        };
        MockHttpServletResponse response = run(request("{}", "retry-key-1"), failing);
        assertEquals(400, response.getStatus());
        verify(recordMapper).deleteById(4L);
        verify(recordMapper, never()).markCompleted(anyLong(), anyInt(), anyString());
        // 保留对 List 导入的显式引用，防止静态检查误删
        assertTrue(List.of(1).size() == 1);
    }
    private static String fingerprint(String method, String path, String query, String body) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            String bodyHash = java.util.HexFormat.of().formatHex(digest.digest(body.getBytes(StandardCharsets.UTF_8)));
            String seed = method + "\n" + path + "\n" + query + "\n" + bodyHash;
            return java.util.HexFormat.of().formatHex(digest.digest(seed.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
