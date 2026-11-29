package com.ET.security;

import com.ET.user.entity.User;
import com.ET.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    private static final String SECRET =
            "unit-test-secret-key-that-is-definitely-long-enough-for-hmac-sha";
    private static final String EMAIL = "alice@example.com";

    @Mock
    private UserRepository userRepository;

    private JwtTokenProvider tokenProvider;
    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        tokenProvider = new JwtTokenProvider(SECRET, 900_000L, 604_800_000L);
        filter = new JwtAuthenticationFilter(
                tokenProvider, new UserDetailsServiceImpl(userRepository), userRepository);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private User user(int tokenVersion) {
        return User.builder()
                .id(1L).email(EMAIL).passwordHash("hash").fullName("Alice")
                .role(User.Role.USER).isActive(true).emailVerified(true)
                .tokenVersion(tokenVersion)
                .build();
    }

    private MockFilterChain run(String authorizationHeader) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/transactions");
        if (authorizationHeader != null) {
            request.addHeader("Authorization", authorizationHeader);
        }
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return chain;
    }

    @Test
    void shouldAuthenticateRequestWithValidAccessToken() throws Exception {
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(2)));
        String token = tokenProvider.generateAccessToken(EMAIL, 1L, "USER", 2);

        MockFilterChain chain = run("Bearer " + token);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getName()).isEqualTo(EMAIL);
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void shouldRejectTokenWithStaleTokenVersion() throws Exception {
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(1)));
        String revokedToken = tokenProvider.generateAccessToken(EMAIL, 1L, "USER", 0);

        MockFilterChain chain = run("Bearer " + revokedToken);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void shouldNotAuthenticateWithRefreshToken() throws Exception {
        String refreshToken = tokenProvider.generateRefreshToken(EMAIL, 0);

        run("Bearer " + refreshToken);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void shouldNotAuthenticateWhenUserNoLongerExists() throws Exception {
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());
        String token = tokenProvider.generateAccessToken(EMAIL, 1L, "USER", 0);

        run("Bearer " + token);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void shouldIgnoreInvalidMissingOrNonBearerAuthorization() throws Exception {
        MockFilterChain invalid = run("Bearer not-a-real-token");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(invalid.getRequest()).isNotNull();

        MockFilterChain missing = run(null);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(missing.getRequest()).isNotNull();

        String token = tokenProvider.generateAccessToken(EMAIL, 1L, "USER", 0);
        run("Basic " + token);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
