package com.ET.user.service;

import com.ET.exception.BusinessException;
import com.ET.exception.ResourceNotFoundException;
import com.ET.security.JwtTokenProvider;
import com.ET.user.dto.AuthResponse;
import com.ET.user.dto.LoginRequest;
import com.ET.user.dto.RegisterRequest;
import com.ET.user.entity.User;
import com.ET.user.entity.VerificationToken;
import com.ET.user.repository.UserRepository;
import com.ET.user.repository.VerificationTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    private static final String SECRET =
            "unit-test-secret-key-that-is-definitely-long-enough-for-hmac-sha";
    private static final String EMAIL = "alice@example.com";

    // Must match the minutes passed to issueToken() in UserService
    private static final long VERIFY_TOKEN_MINUTES = 60;

    @Mock private UserRepository userRepository;
    @Mock private VerificationTokenRepository tokenRepository;
    @Mock private AuthenticationManager authenticationManager;
    @Mock private EmailService emailService;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private JwtTokenProvider jwtTokenProvider;
    private UserService userService;

    @BeforeEach
    void setUp() {
        jwtTokenProvider = new JwtTokenProvider(SECRET, 900_000L, 604_800_000L);
        userService = new UserService(userRepository, tokenRepository, passwordEncoder,
                jwtTokenProvider, authenticationManager, emailService);
    }

    private User user(boolean verified, int tokenVersion) {
        return User.builder()
                .id(7L).email(EMAIL).fullName("Alice")
                .passwordHash(passwordEncoder.encode("OldPassword1"))
                .role(User.Role.USER).isActive(true)
                .emailVerified(verified).tokenVersion(tokenVersion)
                .build();
    }

    private VerificationToken token(VerificationToken.Type type, LocalDateTime expiresAt, boolean used) {
        return VerificationToken.builder()
                .id(1L).userId(7L).token("tok-123").type(type)
                .expiresAt(expiresAt).used(used)
                .build();
    }

    @Nested
    class Register {

        @Test
        void shouldRegisterUserWithEncodedPasswordAndSendVerificationEmail() {
            when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
            when(userRepository.save(any(User.class))).thenAnswer(inv -> {
                User u = inv.getArgument(0);
                u.setId(7L);
                return u;
            });

            LocalDateTime before = LocalDateTime.now();
            AuthResponse response = userService.register(
                    new RegisterRequest("Alice", EMAIL, "Password123"));
            LocalDateTime after = LocalDateTime.now();

            assertThat(response.accessToken()).isNull();
            assertThat(response.refreshToken()).isNull();
            assertThat(response.user().email()).isEqualTo(EMAIL);

            ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
            verify(userRepository).save(userCaptor.capture());
            User saved = userCaptor.getValue();
            assertThat(saved.getPasswordHash()).isNotEqualTo("Password123");
            assertThat(passwordEncoder.matches("Password123", saved.getPasswordHash())).isTrue();
            assertThat(saved.isEmailVerified()).isFalse();
            assertThat(saved.isActive()).isTrue();
            assertThat(saved.getRole()).isEqualTo(User.Role.USER);

            ArgumentCaptor<VerificationToken> tokenCaptor = ArgumentCaptor.forClass(VerificationToken.class);
            verify(tokenRepository).save(tokenCaptor.capture());
            VerificationToken issued = tokenCaptor.getValue();
            assertThat(issued.getType()).isEqualTo(VerificationToken.Type.EMAIL_VERIFY);
            assertThat(issued.getUserId()).isEqualTo(7L);
            assertThat(issued.isUsed()).isFalse();
            assertThat(issued.getExpiresAt())
                    .isBetween(before.plusMinutes(VERIFY_TOKEN_MINUTES),
                            after.plusMinutes(VERIFY_TOKEN_MINUTES));

            verify(emailService).sendVerificationEmail(EMAIL, issued.getToken());
        }

        @Test
        void shouldRejectRegistrationWhenEmailAlreadyExists() {
            when(userRepository.existsByEmail(EMAIL)).thenReturn(true);

            assertThatThrownBy(() -> userService.register(new RegisterRequest("Alice", EMAIL, "Password123")))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("Email is already registered");

            verify(userRepository, never()).save(any());
            verifyNoInteractions(tokenRepository, emailService);
        }

        @Test
        void shouldFailRegistrationWhenVerificationEmailCannotBeSent() {
            when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
            when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
            doThrow(new RuntimeException("Email provider down"))
                    .when(emailService).sendVerificationEmail(anyString(), anyString());

            assertThatThrownBy(() -> userService.register(new RegisterRequest("Alice", EMAIL, "Password123")))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("Unable to send verification email");
        }
    }

    @Nested
    class VerifyEmail {

        @Test
        void shouldVerifyEmailAndConsumeToken() {
            VerificationToken token = token(VerificationToken.Type.EMAIL_VERIFY, LocalDateTime.now().plusMinutes(10), false);
            User user = user(false, 0);
            when(tokenRepository.findByTokenAndType("tok-123", VerificationToken.Type.EMAIL_VERIFY))
                    .thenReturn(Optional.of(token));
            when(userRepository.findById(7L)).thenReturn(Optional.of(user));

            userService.verifyEmail("tok-123");

            assertThat(user.isEmailVerified()).isTrue();
            assertThat(token.isUsed()).isTrue();
            verify(userRepository).save(user);
            verify(tokenRepository).save(token);
        }

        @Test
        void shouldRejectExpiredVerificationToken() {
            when(tokenRepository.findByTokenAndType("tok-123", VerificationToken.Type.EMAIL_VERIFY))
                    .thenReturn(Optional.of(token(VerificationToken.Type.EMAIL_VERIFY,
                            LocalDateTime.now().minusMinutes(1), false)));

            assertThatThrownBy(() -> userService.verifyEmail("tok-123"))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("Invalid or expired token");
            verify(userRepository, never()).save(any());
        }

        @Test
        void shouldRejectAlreadyUsedVerificationToken() {
            when(tokenRepository.findByTokenAndType("tok-123", VerificationToken.Type.EMAIL_VERIFY))
                    .thenReturn(Optional.of(token(VerificationToken.Type.EMAIL_VERIFY,
                            LocalDateTime.now().plusMinutes(10), true)));

            assertThatThrownBy(() -> userService.verifyEmail("tok-123"))
                    .isInstanceOf(BusinessException.class);
            verify(userRepository, never()).save(any());
        }

        @Test
        void shouldRejectUnknownVerificationToken() {
            when(tokenRepository.findByTokenAndType("nope", VerificationToken.Type.EMAIL_VERIFY))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> userService.verifyEmail("nope"))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("Invalid or expired token");
        }
    }

    @Nested
    class Login {

        @Test
        void shouldIssueAccessAndRefreshTokensForVerifiedUser() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(true, 2)));

            AuthResponse response = userService.login(new LoginRequest(EMAIL, "OldPassword1"));

            assertThat(response.tokenType()).isEqualTo("Bearer");
            assertThat(jwtTokenProvider.extractTokenType(response.accessToken())).isEqualTo("access");
            assertThat(jwtTokenProvider.extractUserId(response.accessToken())).isEqualTo(7L);
            assertThat(jwtTokenProvider.extractTokenVersion(response.accessToken())).isEqualTo(2);
            assertThat(jwtTokenProvider.extractTokenType(response.refreshToken())).isEqualTo("refresh");
            assertThat(response.user().id()).isEqualTo(7L);
        }

        @Test
        void shouldRejectLoginWhenPasswordIsIncorrect() {
            when(authenticationManager.authenticate(any()))
                    .thenThrow(new BadCredentialsException("Bad credentials"));

            assertThatThrownBy(() -> userService.login(new LoginRequest(EMAIL, "wrong")))
                    .isInstanceOf(BadCredentialsException.class);
            verify(userRepository, never()).findByEmail(anyString());
        }

        @Test
        void shouldRejectLoginWhenEmailIsNotVerified() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(false, 0)));

            assertThatThrownBy(() -> userService.login(new LoginRequest(EMAIL, "OldPassword1")))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("Please verify your email before logging in.");
        }
    }

    @Nested
    class Refresh {

        @Test
        void shouldIssueNewTokensForValidRefreshToken() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(true, 1)));
            String refreshToken = jwtTokenProvider.generateRefreshToken(EMAIL, 1);

            AuthResponse response = userService.refresh(refreshToken);

            assertThat(jwtTokenProvider.validateToken(response.accessToken())).isTrue();
            assertThat(jwtTokenProvider.extractEmail(response.accessToken())).isEqualTo(EMAIL);
        }

        @Test
        void shouldRejectAccessTokenUsedAsRefreshToken() {
            String accessToken = jwtTokenProvider.generateAccessToken(EMAIL, 7L, "USER", 0);

            assertThatThrownBy(() -> userService.refresh(accessToken))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("Invalid token type");
        }

        @Test
        void shouldRejectInvalidRefreshToken() {
            assertThatThrownBy(() -> userService.refresh("garbage"))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("Invalid or expired refresh token");
        }

        @Test
        void shouldRejectRefreshTokenIssuedBeforeLogoutAll() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(true, 1)));
            String staleRefreshToken = jwtTokenProvider.generateRefreshToken(EMAIL, 0);

            assertThatThrownBy(() -> userService.refresh(staleRefreshToken))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("revoked");
        }

        @Test
        void shouldRejectRefreshForDeletedUser() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> userService.refresh(jwtTokenProvider.generateRefreshToken(EMAIL, 0)))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Test
    void shouldIncrementTokenVersionOnLogoutFromAllDevices() {
        User user = user(true, 3);
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));

        userService.logoutAllDevices(7L);

        assertThat(user.getTokenVersion()).isEqualTo(4);
        verify(userRepository).save(user);
    }

    @Nested
    class PasswordReset {

        @Test
        void shouldIssueResetTokenAndSendEmailForExistingUser() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(true, 0)));

            userService.forgotPassword(EMAIL);

            ArgumentCaptor<VerificationToken> captor = ArgumentCaptor.forClass(VerificationToken.class);
            verify(tokenRepository).save(captor.capture());
            assertThat(captor.getValue().getType()).isEqualTo(VerificationToken.Type.PASSWORD_RESET);
            verify(emailService).sendPasswordResetEmail(EMAIL, captor.getValue().getToken());
        }

        @Test
        void shouldSilentlyIgnoreForgotPasswordForUnknownEmail() {
            when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

            assertThatCode(() -> userService.forgotPassword("ghost@example.com")).doesNotThrowAnyException();

            verifyNoInteractions(tokenRepository, emailService);
        }

        @Test
        void shouldResetPasswordAndRevokeExistingSessions() {
            User user = user(true, 2);
            VerificationToken token = token(VerificationToken.Type.PASSWORD_RESET, LocalDateTime.now().plusMinutes(30), false);
            when(tokenRepository.findByTokenAndType("tok-123", VerificationToken.Type.PASSWORD_RESET))
                    .thenReturn(Optional.of(token));
            when(userRepository.findById(7L)).thenReturn(Optional.of(user));

            userService.resetPassword("tok-123", "NewPassword9");

            assertThat(passwordEncoder.matches("NewPassword9", user.getPasswordHash())).isTrue();
            assertThat(passwordEncoder.matches("OldPassword1", user.getPasswordHash())).isFalse();
            assertThat(user.getTokenVersion()).isEqualTo(3);
            assertThat(token.isUsed()).isTrue();
        }

        @Test
        void shouldRejectExpiredResetTokenWithoutChangingPassword() {
            when(tokenRepository.findByTokenAndType("tok-123", VerificationToken.Type.PASSWORD_RESET))
                    .thenReturn(Optional.of(token(VerificationToken.Type.PASSWORD_RESET,
                            LocalDateTime.now().minusSeconds(1), false)));

            assertThatThrownBy(() -> userService.resetPassword("tok-123", "NewPassword9"))
                    .isInstanceOf(BusinessException.class);
            verify(userRepository, never()).save(any());
        }
    }

    @Nested
    class ResendVerification {

        @Test
        void shouldResendVerificationEmailForUnverifiedUser() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(false, 0)));

            userService.resendVerification(EMAIL);

            verify(tokenRepository).save(any(VerificationToken.class));
            verify(emailService).sendVerificationEmail(eq(EMAIL), anyString());
        }

        @Test
        void shouldNotResendVerificationForAlreadyVerifiedUser() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(true, 0)));

            userService.resendVerification(EMAIL);

            verifyNoInteractions(tokenRepository, emailService);
        }

        @Test
        void shouldNotRevealWhetherEmailExistsWhenResendingVerification() {
            when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

            assertThatCode(() -> userService.resendVerification("ghost@example.com"))
                    .doesNotThrowAnyException();

            verifyNoInteractions(tokenRepository, emailService);
        }
    }

    @Test
    void shouldReturnAuthenticatedUserProfile() {
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user(true, 0)));
        org.springframework.security.core.userdetails.User principal =
                new org.springframework.security.core.userdetails.User(EMAIL, "x", java.util.List.of());

        assertThat(userService.getMe(principal).email()).isEqualTo(EMAIL);
    }
}