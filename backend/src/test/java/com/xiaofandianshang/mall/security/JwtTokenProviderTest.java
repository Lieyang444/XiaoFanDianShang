package com.xiaofandianshang.mall.security;

import com.xiaofandianshang.mall.config.JwtProperties;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtTokenProviderTest {

    private static final String SECRET = "unit-test-jwt-secret-key-with-enough-length-123456";

    private JwtTokenProvider providerWith(String secret, long expirationMs) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        properties.setExpirationMs(expirationMs);
        return new JwtTokenProvider(properties);
    }

    private UserPrincipal principal() {
        return new UserPrincipal(7L, "alice", "encoded-password", "爱丽丝", "USER");
    }

    @Test
    void generatesAndParsesToken() {
        JwtTokenProvider provider = providerWith(SECRET, 60_000L);

        String token = provider.generateToken(principal());

        assertTrue(provider.validateToken(token));
        assertEquals("alice", provider.getUsername(token));
    }

    @Test
    void rejectsTamperedToken() {
        JwtTokenProvider provider = providerWith(SECRET, 60_000L);
        String token = provider.generateToken(principal());
        String tampered = token.substring(0, token.length() - 2) + (token.endsWith("a") ? "bb" : "aa");

        assertFalse(provider.validateToken(tampered));
    }

    @Test
    void rejectsExpiredToken() throws InterruptedException {
        JwtTokenProvider provider = providerWith(SECRET, 1L);
        String token = provider.generateToken(principal());
        Thread.sleep(20L);

        assertFalse(provider.validateToken(token));
    }

    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        JwtTokenProvider issuer = providerWith(SECRET, 60_000L);
        JwtTokenProvider verifier = providerWith("another-secret-key-with-at-least-32-bytes-length", 60_000L);
        String token = issuer.generateToken(principal());

        assertFalse(verifier.validateToken(token));
    }

    @Test
    void rejectsUnsecuredAlgNoneToken() {
        JwtTokenProvider provider = providerWith(SECRET, 60_000L);
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(
                "{\"sub\":\"alice\",\"uid\":7,\"role\":\"USER\"}".getBytes(StandardCharsets.UTF_8));
        String unsecured = header + "." + payload + ".";

        assertFalse(provider.validateToken(unsecured));
    }

    @Test
    void rejectsShortSecret() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> providerWith("too-short", 60_000L));
        assertTrue(ex.getMessage().contains("32"));
    }

    @Test
    void rejectsBlankSecret() {
        assertThrows(IllegalStateException.class, () -> providerWith("   ", 60_000L));
    }

    @Test
    void includesUserClaims() {
        JwtTokenProvider provider = providerWith(SECRET, 60_000L);
        String token = provider.generateToken(principal());

        Claims claims = io.jsonwebtoken.Jwts.parserBuilder()
                .setSigningKey(io.jsonwebtoken.security.Keys.hmacShaKeyFor(SECRET.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .build()
                .parseClaimsJws(token)
                .getBody();

        assertEquals("alice", claims.getSubject());
        assertEquals(7, claims.get("uid", Integer.class));
        assertEquals("USER", claims.get("role", String.class));
    }
}
