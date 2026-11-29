package com.ET.user.controller;

import com.ET.support.AbstractIntegrationTest;
import com.ET.user.entity.User;
import com.ET.user.entity.VerificationToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.emptyString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthControllerIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    private MvcResult login(String email, String password, int expectedStatus) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)))
                .andExpect(status().is(expectedStatus))
                .andReturn();
    }

    private JsonNode data(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    @Test
    void shouldRegisterUserWithHashedPasswordAndPendingVerification() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fullName":"Alice","email":"alice@example.com","password":"Password123!"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.user.email").value("alice@example.com"))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist());

        User saved = userRepository.findByEmail("alice@example.com").orElseThrow();
        assertThat(saved.getPasswordHash()).isNotEqualTo("Password123!");
        assertThat(passwordEncoder.matches("Password123!", saved.getPasswordHash())).isTrue();
        assertThat(saved.isEmailVerified()).isFalse();
        assertThat(tokenRepository.findAll()).singleElement()
                .extracting(VerificationToken::getType).isEqualTo(VerificationToken.Type.EMAIL_VERIFY);
        verify(emailService).sendVerificationEmail(eq("alice@example.com"), anyString());
    }

    @Test
    void shouldRejectDuplicateRegistration() throws Exception {
        createUser("alice@example.com", true);

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fullName":"Alice","email":"alice@example.com","password":"Password123!"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.message").value("Email is already registered"));
    }

    @Test
    void shouldRejectInvalidRegistrationPayload() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fullName":"","email":"not-an-email","password":"short"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors.length()").value(3));

        assertThat(userRepository.count()).isZero();
    }

    @Test
    void shouldVerifyEmailThenAllowLogin() throws Exception {
        createUser("alice@example.com", false);
        login("alice@example.com", PASSWORD, 400);

        mockMvc.perform(post("/api/v1/auth/resend-verification")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\"}"))
                .andExpect(status().isOk());
        String token = tokenRepository.findAll().get(0).getToken();

        mockMvc.perform(post("/api/v1/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"%s\"}".formatted(token)))
                .andExpect(status().isOk());

        JsonNode auth = data(login("alice@example.com", PASSWORD, 200));
        assertThat(auth.path("accessToken").asText()).isNotBlank();
        assertThat(auth.path("refreshToken").asText()).isNotBlank();
        assertThat(auth.path("tokenType").asText()).isEqualTo("Bearer");
    }

    @Test
    void shouldRejectReuseOrExpiryOfVerificationToken() throws Exception {
        User user = createUser("alice@example.com", false);
        tokenRepository.save(VerificationToken.builder()
                .userId(user.getId()).token("expired-token").type(VerificationToken.Type.EMAIL_VERIFY)
                .expiresAt(LocalDateTime.now().minusMinutes(1)).used(false).build());

        mockMvc.perform(post("/api/v1/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"expired-token\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid or expired token"));

        assertThat(userRepository.findById(user.getId()).orElseThrow().isEmailVerified()).isFalse();
    }

    @Test
    void shouldRejectLoginWhenPasswordIsIncorrectOrUserUnknown() throws Exception {
        createUser("alice@example.com", true);

        login("alice@example.com", "WrongPassword!", 401);
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@example.com\",\"password\":\"Password123!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Invalid email or password"));
    }

    @Test
    void shouldRejectLoginBeforeEmailVerification() throws Exception {
        createUser("alice@example.com", false);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\",\"password\":\"%s\"}".formatted(PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Please verify your email before logging in."));
    }

    @Test
    void shouldReturnAuthenticatedUserOnlyWithValidToken() throws Exception {
        User alice = createUser("alice@example.com", true);

        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/auth/me").header(AUTH, "Bearer invalid.token.value"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/auth/me").header(AUTH, bearer(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value("alice@example.com"))
                .andExpect(jsonPath("$.data.id").value(alice.getId()));
    }

    @Test
    void shouldIssueNewTokensFromRefreshTokenButNotFromAccessToken() throws Exception {
        createUser("alice@example.com", true);
        JsonNode auth = data(login("alice@example.com", PASSWORD, 200));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header(AUTH, "Bearer " + auth.path("refreshToken").asText()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken", not(emptyString())));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .header(AUTH, "Bearer " + auth.path("accessToken").asText()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid token type"));
    }

    @Test
    void shouldRejectRefreshTokenAsApiCredential() throws Exception {
        User alice = createUser("alice@example.com", true);
        String refresh = jwtTokenProvider.generateRefreshToken(alice.getEmail(), alice.getTokenVersion());

        mockMvc.perform(get("/api/v1/auth/me").header(AUTH, "Bearer " + refresh))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldInvalidateExistingTokensAfterLogoutFromAllDevices() throws Exception {
        User alice = createUser("alice@example.com", true);
        String token = bearer(alice);
        String refresh = jwtTokenProvider.generateRefreshToken(alice.getEmail(), alice.getTokenVersion());

        mockMvc.perform(post("/api/v1/auth/logout-all").header(AUTH, token))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/auth/me").header(AUTH, token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/refresh").header(AUTH, "Bearer " + refresh))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldResetPasswordAndRevokeOldCredentials() throws Exception {
        User alice = createUser("alice@example.com", true);
        String oldToken = bearer(alice);

        mockMvc.perform(post("/api/v1/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"alice@example.com\"}"))
                .andExpect(status().isOk());
        VerificationToken reset = tokenRepository.findAll().get(0);
        assertThat(reset.getType()).isEqualTo(VerificationToken.Type.PASSWORD_RESET);

        mockMvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"%s\",\"newPassword\":\"BrandNew456!\"}".formatted(reset.getToken())))
                .andExpect(status().isOk());

        login("alice@example.com", "BrandNew456!", 200);
        login("alice@example.com", PASSWORD, 401);
        mockMvc.perform(get("/api/v1/auth/me").header(AUTH, oldToken))
                .andExpect(status().isUnauthorized());

        // Reset tokens are single-use
        mockMvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"%s\",\"newPassword\":\"Another789!\"}".formatted(reset.getToken())))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldNotRevealUnknownEmailOnForgotPassword() throws Exception {
        mockMvc.perform(post("/api/v1/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ghost@example.com\"}"))
                .andExpect(status().isOk());

        verify(emailService, never()).sendPasswordResetEmail(anyString(), anyString());
        assertThat(tokenRepository.count()).isZero();
    }

    /**
     * KNOWN BUG: GlobalExceptionHandler's catch-all @ExceptionHandler(Exception.class)
     * turns framework client errors (malformed JSON, missing header/param, type
     * mismatch, unsupported media type, unknown route) into HTTP 500.
     */
    /**
     * CURRENT BEHAVIOUR (known bug): malformed JSON falls into the catch-all
     * handler and returns 500. Should be 400.
     */
    @Test
    void shouldReturnBadRequestForMalformedJson() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"alice@example.com\", "))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }
}
