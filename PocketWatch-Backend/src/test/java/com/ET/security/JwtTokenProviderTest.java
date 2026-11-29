package com.ET.security;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenProviderTest {

    private static final String SECRET =
            "unit-test-secret-key-that-is-definitely-long-enough-for-hmac-sha";
    private static final String OTHER_SECRET =
            "another-unit-test-secret-key-that-is-also-long-enough-for-hmac-sha";

    private JwtTokenProvider provider;

    @BeforeEach
    void setUp() {
        provider = new JwtTokenProvider(SECRET, 900_000L, 604_800_000L);
    }

    @Test
    void shouldGenerateAccessTokenContainingUserClaims() {
        String token = provider.generateAccessToken("alice@example.com", 42L, "USER", 3);

        assertThat(provider.validateToken(token)).isTrue();
        assertThat(provider.extractEmail(token)).isEqualTo("alice@example.com");
        assertThat(provider.extractUserId(token)).isEqualTo(42L);
        assertThat(provider.extractTokenType(token)).isEqualTo("access");
        assertThat(provider.extractTokenVersion(token)).isEqualTo(3);
    }

    @Test
    void shouldGenerateRefreshTokenWithRefreshTypeAndNoUserId() {
        String token = provider.generateRefreshToken("alice@example.com", 5);

        assertThat(provider.validateToken(token)).isTrue();
        assertThat(provider.extractTokenType(token)).isEqualTo("refresh");
        assertThat(provider.extractEmail(token)).isEqualTo("alice@example.com");
        assertThat(provider.extractTokenVersion(token)).isEqualTo(5);
        assertThat(provider.extractUserId(token)).isNull();
    }

    @Test
    void shouldRejectExpiredJwtToken() {
        JwtTokenProvider expiringProvider = new JwtTokenProvider(SECRET, -60_000L, -60_000L);
        String token = expiringProvider.generateAccessToken("alice@example.com", 1L, "USER", 0);

        assertThat(provider.validateToken(token)).isFalse();
        assertThatThrownBy(() -> provider.extractEmail(token)).isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void shouldRejectTokenSignedWithDifferentSecret() {
        JwtTokenProvider foreign = new JwtTokenProvider(OTHER_SECRET, 900_000L, 604_800_000L);
        String token = foreign.generateAccessToken("mallory@example.com", 9L, "ADMIN", 0);

        assertThat(provider.validateToken(token)).isFalse();
    }

    @Test
    void shouldRejectTamperedToken() {
        String token = provider.generateAccessToken("alice@example.com", 1L, "USER", 0);
        String[] parts = token.split("\\.");
        // Swap in a payload from a different token while keeping the original signature
        String otherPayload = provider.generateAccessToken("admin@example.com", 1L, "ADMIN", 0).split("\\.")[1];
        String tampered = parts[0] + "." + otherPayload + "." + parts[2];

        assertThat(provider.validateToken(tampered)).isFalse();
    }

    @Test
    void shouldRejectNullBlankAndMalformedTokens() {
        assertThat(provider.validateToken(null)).isFalse();
        assertThat(provider.validateToken("   ")).isFalse();
        assertThat(provider.validateToken("not.a.jwt")).isFalse();
        assertThat(provider.validateToken("garbage")).isFalse();
    }

    @Test
    void shouldDefaultTokenVersionToZeroWhenClaimIsMissing() {
        String legacyToken = Jwts.builder()
                .subject("legacy@example.com")
                .claim("type", "access")
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertThat(provider.validateToken(legacyToken)).isTrue();
        assertThat(provider.extractTokenVersion(legacyToken)).isZero();
    }
}
