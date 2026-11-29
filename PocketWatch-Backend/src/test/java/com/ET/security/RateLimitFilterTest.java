package com.ET.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    private static final String LOGIN = "/api/v1/auth/login";

    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        filter = new RateLimitFilter();
        ReflectionTestUtils.setField(filter, "rateLimitEnabled", true);
    }

    private MockHttpServletResponse send(String uri, String remoteAddr, String forwardedFor) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setRemoteAddr(remoteAddr);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void shouldAllowLoginRequestsWithinLimitAndRejectBeyondIt() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(send(LOGIN, "10.0.0.1", null).getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse rejected = send(LOGIN, "10.0.0.1", null);

        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getContentAsString()).contains("Too many attempts");
    }

    @Test
    void shouldNotInvokeFilterChainWhenRateLimited() throws Exception {
        for (int i = 0; i < 3; i++) {
            send("/api/v1/auth/forgot-password", "10.0.0.2", null);
        }
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/forgot-password");
        request.setRemoteAddr("10.0.0.2");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void shouldIsolateLimitsBetweenClientIps() throws Exception {
        for (int i = 0; i < 6; i++) {
            send(LOGIN, "10.0.0.1", null);
        }

        assertThat(send(LOGIN, "10.0.0.99", null).getStatus()).isEqualTo(200);
    }

    @Test
    void shouldIsolateLimitsBetweenEndpoints() throws Exception {
        for (int i = 0; i < 6; i++) {
            send(LOGIN, "10.0.0.1", null);
        }

        assertThat(send("/api/v1/auth/register", "10.0.0.1", null).getStatus()).isEqualTo(200);
    }

    @Test
    void shouldUseFirstForwardedForAddressAsClientKey() throws Exception {
        for (int i = 0; i < 5; i++) {
            // Different proxy addresses, same original client
            send(LOGIN, "172.16.0." + i, "203.0.113.5, 172.16.0." + i);
        }

        assertThat(send(LOGIN, "172.16.0.200", "203.0.113.5").getStatus()).isEqualTo(429);
    }

    @Test
    void shouldNeverLimitUnlistedPaths() throws Exception {
        for (int i = 0; i < 50; i++) {
            assertThat(send("/api/v1/transactions", "10.0.0.1", null).getStatus()).isEqualTo(200);
        }
    }

    @Test
    void shouldNotLimitWhenRateLimitingIsDisabled() throws Exception {
        ReflectionTestUtils.setField(filter, "rateLimitEnabled", false);

        for (int i = 0; i < 20; i++) {
            assertThat(send(LOGIN, "10.0.0.1", null).getStatus()).isEqualTo(200);
        }
    }
}
