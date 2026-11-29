package com.ET.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UserRateLimitFilterTest {

    private static final String CHAT = "/api/v1/ai/chat";
    private static final String UPLOADS = "/api/v1/uploads";

    private UserRateLimitFilter filter;

    @BeforeEach
    void setUp() {
        filter = new UserRateLimitFilter();
        ReflectionTestUtils.setField(filter, "rateLimitEnabled", true);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(String email) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        email, null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }

    private int send(String uri, String remoteAddr) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setRemoteAddr(remoteAddr);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test
    void shouldAllowTwentyChatRequestsPerUserThenReject() throws Exception {
        authenticateAs("alice@example.com");

        for (int i = 0; i < 20; i++) {
            assertThat(send(CHAT, "10.0.0.1")).isEqualTo(200);
        }
        assertThat(send(CHAT, "10.0.0.1")).isEqualTo(429);
    }

    @Test
    void shouldIsolateLimitsBetweenUsersSharingAnIp() throws Exception {
        authenticateAs("alice@example.com");
        for (int i = 0; i < 6; i++) {
            send(UPLOADS, "10.0.0.1");
        }
        assertThat(send(UPLOADS, "10.0.0.1")).isEqualTo(429);

        authenticateAs("bob@example.com");
        assertThat(send(UPLOADS, "10.0.0.1")).isEqualTo(200);
    }

    @Test
    void shouldFallBackToClientIpWhenUnauthenticated() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(send(UPLOADS, "10.0.0.1")).isEqualTo(200);
        }
        assertThat(send(UPLOADS, "10.0.0.1")).isEqualTo(429);
        assertThat(send(UPLOADS, "10.0.0.2")).isEqualTo(200);
    }

    @Test
    void shouldNotLimitUnlistedPaths() throws Exception {
        authenticateAs("alice@example.com");
        for (int i = 0; i < 30; i++) {
            assertThat(send("/api/v1/analytics/summary", "10.0.0.1")).isEqualTo(200);
        }
    }
}
