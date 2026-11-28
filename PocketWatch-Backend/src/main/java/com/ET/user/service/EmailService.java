package com.ET.user.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailService {

    private static final String EXPIRY_TEXT = "1 hour";

    private final RestClient restClient;

    @Value("${app.frontend-url}")
    private String frontendUrl;

    @Value("${brevo.api-key}")
    private String brevoApiKey;

    @Value("${brevo.from-address}")
    private String fromAddress;

    @Value("${brevo.from-name:PocketWatch}")
    private String fromName;

    private static final String BREVO_API_URL = "https://api.brevo.com/v3/smtp/email";

    // ============================================================
    // VERIFY EMAIL
    // ============================================================

    @Async("fileProcessingExecutor")
    public void sendVerificationEmail(String to, String token) {
        String link = frontendUrl + "/verify-email?token=" + token;

        String text = "Welcome to PocketWatch!\n\n"
                + "Please verify your email address to activate your account:\n"
                + link + "\n\n"
                + "This link expires in " + EXPIRY_TEXT + ".\n\n"
                + "Note: If this link has expired for any reason, try logging in with the same "
                + "email address and a new verification link will be sent to you.\n\n"
                + "If you didn't create a PocketWatch account, you can safely ignore this email.";

        String html = """
                <div style="font-family: Arial, sans-serif; max-width: 480px; margin: 0 auto; color: #222;">
                  <h2>Verify your PocketWatch email</h2>
                  <p>Welcome to PocketWatch! Please confirm your email address to activate your account.</p>
                  <p style="margin: 24px 0;">
                    <a href="%s" style="background: #2563eb; color: #ffffff; padding: 12px 24px;
                       border-radius: 6px; text-decoration: none; display: inline-block;">Verify Email</a>
                  </p>
                  <p>This link expires in <strong>%s</strong>.</p>
                  <p style="background: #fff8e1; border-left: 4px solid #f59e0b; padding: 12px;">
                    <strong>Note:</strong> If this link has expired for any reason, try logging in with
                    the same email address and a new verification link will be sent to you.
                  </p>
                  <p style="color: #666; font-size: 13px;">
                    If you didn't create a PocketWatch account, you can safely ignore this email.
                  </p>
                </div>
                """.formatted(link, EXPIRY_TEXT);

        send(to, "Verify your PocketWatch email", text, html);
    }

    // ============================================================
    // RESET PASSWORD
    // ============================================================

    @Async("fileProcessingExecutor")
    public void sendPasswordResetEmail(String to, String token) {
        String link = frontendUrl + "/reset-password?token=" + token;

        String text = "We received a request to reset your PocketWatch password.\n\n"
                + "Reset your password here:\n"
                + link + "\n\n"
                + "This link expires in " + EXPIRY_TEXT + ".\n\n"
                + "If you didn't request this, you can safely ignore this email. "
                + "Your password will not change.";

        String html = """
                <div style="font-family: Arial, sans-serif; max-width: 480px; margin: 0 auto; color: #222;">
                  <h2>Reset your PocketWatch password</h2>
                  <p>We received a request to reset your password.</p>
                  <p style="margin: 24px 0;">
                    <a href="%s" style="background: #2563eb; color: #ffffff; padding: 12px 24px;
                       border-radius: 6px; text-decoration: none; display: inline-block;">Reset Password</a>
                  </p>
                  <p>This link expires in <strong>%s</strong>.</p>
                  <p style="color: #666; font-size: 13px;">
                    If you didn't request this, you can safely ignore this email. Your password will not change.
                  </p>
                </div>
                """.formatted(link, EXPIRY_TEXT);

        send(to, "Reset your PocketWatch password", text, html);
    }

    // ============================================================
    // SEND VIA BREVO
    // ============================================================

    private void send(String to, String subject, String textBody, String htmlBody) {
        try {
            Map<String, Object> payload = Map.of(
                    "sender", Map.of("email", fromAddress, "name", fromName),
                    "to", List.of(Map.of("email", to)),
                    "subject", subject,
                    "htmlContent", htmlBody,
                    "textContent", textBody
            );

            restClient.post()
                    .uri(BREVO_API_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("api-key", brevoApiKey)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            log.info("Email sent to {}: {}", to, subject);
        } catch (Exception e) {
            log.error("Failed to send email to {} ({}): {}", to, subject, e.getMessage());
        }
    }
}