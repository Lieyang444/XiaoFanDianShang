package com.xiaofandianshang.mall.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.config.JwtProperties;
import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.entity.UserStatus;
import com.xiaofandianshang.mall.repository.IdempotencyRecordMapper;
import com.xiaofandianshang.mall.repository.UserMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthStateGateFilterTest {

    private UserMapper userMapper;
    private JwtTokenProvider tokenProvider;
    private IdempotencyFilter idempotencyFilter;
    private JwtAuthenticationFilter filter;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        idempotencyFilter = new IdempotencyFilter(mock(IdempotencyRecordMapper.class),
                new ApiErrorWriter(objectMapper), objectMapper,
                Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai")));
        JwtProperties props = new JwtProperties();
        props.setSecret("unit-test-jwt-secret-key-with-enough-length-123456");
        props.setExpirationMs(60000L);
        tokenProvider = new JwtTokenProvider(props);
        filter = new JwtAuthenticationFilter(tokenProvider, userMapper,
                new ApiErrorWriter(objectMapper), idempotencyFilter);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private User user(String status) {
        return User.builder().id(1L).username("u1").nickname("用户").role("BUYER").status(status).build();
    }

    private MockHttpServletRequest request(String method, String path) {
        return new MockHttpServletRequest(method, path);
    }

    private void withToken(MockHttpServletRequest request, User user) {
        String token = tokenProvider.generateToken(UserPrincipal.from(user));
        request.addHeader("Authorization", "Bearer " + token);
        when(userMapper.findByUsername(user.getUsername())).thenReturn(user);
    }

    private MockHttpServletResponse run(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> {
        };
        filter.doFilter(request, response, chain);
        return response;
    }

    @Test
    void activeUserIsAuthenticated() throws Exception {
        MockHttpServletRequest request = request("GET", "/api/users/me");
        User active = user(UserStatus.ACTIVE);
        withToken(request, active);
        run(request);
        assertNotNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals("u1", ((UserPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal()).getUsername());
    }

    @Test
    void lockedAndDeletedUsersGetStateErrors() throws Exception {
        MockHttpServletRequest lockedRequest = request("GET", "/api/orders");
        withToken(lockedRequest, user(UserStatus.LOCKED));
        MockHttpServletResponse locked = run(lockedRequest);
        assertEquals(423, locked.getStatus());
        assertEquals("ACCOUNT_LOCKED", objectMapper.readTree(locked.getContentAsString()).path("error").path("code").asText());

        SecurityContextHolder.clearContext();
        MockHttpServletRequest deletedRequest = request("GET", "/api/orders");
        withToken(deletedRequest, user(UserStatus.DELETED));
        MockHttpServletResponse deleted = run(deletedRequest);
        assertEquals(401, deleted.getStatus());
        assertEquals("ACCOUNT_DELETED", objectMapper.readTree(deleted.getContentAsString()).path("error").path("code").asText());
    }

    @Test
    void missingOrInvalidTokenPassesAsAnonymous() throws Exception {
        MockHttpServletRequest request = request("GET", "/api/users/me");
        MockHttpServletResponse response = run(request);
        assertEquals(200, response.getStatus());
        assertFalse(SecurityContextHolder.getContext().getAuthentication() != null
                && SecurityContextHolder.getContext().getAuthentication().isAuthenticated());

        MockHttpServletRequest bad = request("GET", "/api/products");
        bad.addHeader("Authorization", "Bearer not-a-token");
        run(bad);
        assertEquals(null, SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void nonActiveTokenOnAdminPathIsForbidden() throws Exception {
        MockHttpServletRequest request = request("GET", "/api/admin/stats");
        withToken(request, user(UserStatus.LOCKED));
        MockHttpServletResponse response = run(request);
        assertEquals(403, response.getStatus());
        assertEquals("FORBIDDEN", objectMapper.readTree(response.getContentAsString()).path("error").path("code").asText());
    }

    @Test
    void removedAuthRoutesReturn404AndWrongMethod405() throws Exception {
        MockHttpServletResponse register = run(request("POST", "/api/auth/register"));
        assertEquals(404, register.getStatus());
        assertEquals("ROUTE_NOT_FOUND", objectMapper.readTree(register.getContentAsString()).path("error").path("code").asText());

        MockHttpServletResponse wrongMethod = run(request("GET", "/api/auth/login"));
        assertEquals(405, wrongMethod.getStatus());
        assertEquals("POST", wrongMethod.getHeader("Allow"));

        MockHttpServletResponse patchMe = run(request("PATCH", "/api/users/me"));
        assertEquals(405, patchMe.getStatus());
    }

    @Test
    void activeNonAdminTokenAuthenticatedForRoleCheck() throws Exception {
        MockHttpServletRequest request = request("GET", "/api/admin/stats");
        withToken(request, user(UserStatus.ACTIVE));
        run(request);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth);
        assertFalse(auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")));
        assertEquals("ROLE_BUYER", auth.getAuthorities().iterator().next().getAuthority());
    }

    @Test
    void wechatLoginIsAllowedAuthPostPath() throws Exception {
        MockHttpServletRequest request = request("POST", "/api/auth/wechat-login");
        MockHttpServletResponse response = run(request);
        assertEquals(200, response.getStatus());
    }

    @Test
    void publicAvatarPathIgnoresInvalidAndLockedTokens() throws Exception {
        MockHttpServletRequest badToken = request("GET", "/api/files/avatars/550e8400-e29b-41d4-a716-446655440000.png");
        badToken.addHeader("Authorization", "Bearer not-a-token");
        MockHttpServletResponse badResponse = run(badToken);
        assertEquals(200, badResponse.getStatus());

        SecurityContextHolder.clearContext();
        MockHttpServletRequest lockedToken = request("GET", "/api/files/avatars/550e8400-e29b-41d4-a716-446655440000.png");
        withToken(lockedToken, user(UserStatus.LOCKED));
        MockHttpServletResponse lockedResponse = run(lockedToken);
        assertEquals(200, lockedResponse.getStatus());
    }
}
