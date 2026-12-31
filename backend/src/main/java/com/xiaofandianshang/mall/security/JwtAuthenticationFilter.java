package com.xiaofandianshang.mall.security;

import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.entity.UserStatus;
import com.xiaofandianshang.mall.repository.UserMapper;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * 解析 Authorization: Bearer &lt;token&gt; 并执行认证与账号状态门禁，
 * 之后将已认证的写请求交由幂等过滤器处理。
 * 判定顺序：路由/方法 → 令牌 → 状态门禁 → 幂等键 → 业务请求体解析。
 */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);
    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> AUTH_POST_PATHS = Set.of(
            "/api/auth/login", "/api/auth/wechat-login", "/api/auth/sms-code", "/api/auth/phone-login");

    private final JwtTokenProvider jwtTokenProvider;
    private final UserMapper userMapper;
    private final ApiErrorWriter errorWriter;
    private final IdempotencyFilter idempotencyFilter;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        String path = request.getRequestURI();
        String method = request.getMethod();

        if (!checkAuthModuleRoute(request, response, path, method)) {
            return;
        }

        boolean publicRequest = isPublicRequest(path, method);
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            if (!token.isEmpty()) {
                try {
                    if (jwtTokenProvider.validateToken(token)) {
                        String username = jwtTokenProvider.getUsername(token);
                        User user = userMapper.findByUsername(username);
                        if (user != null) {
                            if (handleAuthenticatedUser(request, response, user, path, method, publicRequest)) {
                                return;
                            }
                        }
                    }
                } catch (JwtException | IllegalArgumentException | AuthenticationException ex) {
                    SecurityContextHolder.clearContext();
                    log.debug("JWT 认证失败");
                }
            }
        }
        idempotencyFilter.filter(request, response, filterChain);
    }

    /**
     * @return true 表示已直接写出错误响应并应终止过滤链
     */
    private boolean handleAuthenticatedUser(HttpServletRequest request, HttpServletResponse response, User user,
                                            String path, String method, boolean publicRequest) throws IOException {
        String state = user.getStatus();
        if (publicRequest) {
            if (UserStatus.ACTIVE.equals(state)) {
                authenticate(request, user);
            }
            return false;
        }
        if (path.startsWith("/api/admin/")) {
            if (!UserStatus.ACTIVE.equals(state)) {
                SecurityContextHolder.clearContext();
                errorWriter.write(response, HttpStatus.FORBIDDEN, "FORBIDDEN", "无权访问该资源");
                return true;
            }
            authenticate(request, user);
            return false;
        }
        if (UserStatus.ACTIVE.equals(state)) {
            authenticate(request, user);
            return false;
        }
        if (UserStatus.LOCKED.equals(state)) {
            SecurityContextHolder.clearContext();
            errorWriter.write(response, HttpStatus.LOCKED, "ACCOUNT_LOCKED", "账号已被锁定，请联系平台管理员");
            return true;
        }
        if (UserStatus.DELETED.equals(state)) {
            SecurityContextHolder.clearContext();
            errorWriter.write(response, HttpStatus.UNAUTHORIZED, "ACCOUNT_DELETED", "账号已注销");
            return true;
        }
        SecurityContextHolder.clearContext();
        errorWriter.write(response, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
        return true;
    }

    private boolean checkAuthModuleRoute(HttpServletRequest request, HttpServletResponse response,
                                         String path, String method) throws IOException {
        if (path.startsWith("/api/auth/")) {
            if (!AUTH_POST_PATHS.contains(path)) {
                errorWriter.write(response, HttpStatus.NOT_FOUND, "ROUTE_NOT_FOUND", "接口不存在");
                return false;
            }
            if (!HttpMethod.POST.matches(method)) {
                response.setHeader(HttpHeaders.ALLOW, "POST");
                errorWriter.write(response, HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "请求方法不支持");
                return false;
            }
            return true;
        }
        if ("/api/users/me".equals(path)) {
            if (!HttpMethod.GET.matches(method) && !HttpMethod.PUT.matches(method) && !HttpMethod.DELETE.matches(method)) {
                response.setHeader(HttpHeaders.ALLOW, "GET, PUT, DELETE");
                errorWriter.write(response, HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "请求方法不支持");
                return false;
            }
        }
        return true;
    }

    private boolean isPublicRequest(String path, String method) {
        if (HttpMethod.OPTIONS.matches(method) || "/error".equals(path) || path.startsWith("/api/auth/")) {
            return true;
        }
        if (HttpMethod.POST.matches(method)
                && ("/api/payments/wechat/notify".equals(path) || "/api/refunds/wechat/notify".equals(path))) {
            return true;
        }
        if (!HttpMethod.GET.matches(method)) {
            return false;
        }
        return path.startsWith("/api/products") || path.startsWith("/api/categories")
                || path.startsWith("/api/files/avatars") || path.startsWith("/api/files/products")
                || path.startsWith("/api/files/reviews")
                || path.startsWith("/api/posts")
                || path.startsWith("/v3/api-docs") || path.startsWith("/swagger-ui");
    }

    private void authenticate(HttpServletRequest request, User user) {
        UserPrincipal principal = UserPrincipal.from(user);
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
}
