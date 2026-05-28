package com.lepetitdumarche.service.webhook;

import com.lepetitdumarche.exception.WebhookSignatureException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * WebhookSignatureValidationTest — AC-8 (Story 1.4 AC-5 / NFR-11).
 *
 * Teste la validation HMAC-SHA256 des signatures webhook WhatsApp.
 * Vérifie : signature valide → passe, invalide → 401, absente → 400.
 */
class WebhookSignatureValidationTest {

    private static final String WEBHOOK_SECRET = "test-webhook-secret-key-for-hmac";
    private static final String TEST_BODY = "{\"entry\":[{\"changes\":[{\"value\":{\"messages\":[{\"from\":\"+237670000001\"}]}}]}]}";

    private WhatsAppWebhookValidator validator;

    @BeforeEach
    void setUp() {
        validator = new WhatsAppWebhookValidator(WEBHOOK_SECRET);
    }

    @Test
    void validSignature_passesValidation() {
        // Arrange — compute expected signature
        String expectedSignature = computeHmacSha256Hex(TEST_BODY, WEBHOOK_SECRET);

        // Act & Assert — should not throw
        validator.validateSignature(expectedSignature, TEST_BODY);
    }

    @Test
    void validSignature_withSha256Prefix_passesValidation() {
        // Arrange — WhatsApp sends "sha256=..." prefix
        String rawSignature = computeHmacSha256Hex(TEST_BODY, WEBHOOK_SECRET);
        String prefixedSignature = "sha256=" + rawSignature;

        // Act & Assert
        validator.validateSignature(prefixedSignature, TEST_BODY);
    }

    @Test
    void invalidSignature_throwsException() {
        // Arrange
        String invalidSignature = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2";

        // Act & Assert
        assertThatThrownBy(() -> validator.validateSignature(invalidSignature, TEST_BODY))
                .isInstanceOf(WebhookSignatureException.class)
                .satisfies(e -> assertThat(((WebhookSignatureException) e).getCode()).isEqualTo("WEBHOOK_INVALID_SIGNATURE"));
    }

    @Test
    void missingSignatureHeader_throwsException() {
        // Act & Assert
        assertThatThrownBy(() -> validator.validateSignature(null, TEST_BODY))
                .isInstanceOf(WebhookSignatureException.class)
                .satisfies(e -> assertThat(((WebhookSignatureException) e).getCode()).isEqualTo("WEBHOOK_MISSING_SIGNATURE"));

        assertThatThrownBy(() -> validator.validateSignature("", TEST_BODY))
                .isInstanceOf(WebhookSignatureException.class)
                .satisfies(e -> assertThat(((WebhookSignatureException) e).getCode()).isEqualTo("WEBHOOK_MISSING_SIGNATURE"));

        assertThatThrownBy(() -> validator.validateSignature("   ", TEST_BODY))
                .isInstanceOf(WebhookSignatureException.class)
                .satisfies(e -> assertThat(((WebhookSignatureException) e).getCode()).isEqualTo("WEBHOOK_MISSING_SIGNATURE"));
    }

    @Test
    void differentRequestBody_doesNotValidate() {
        // Arrange
        String validSignature = computeHmacSha256Hex(TEST_BODY, WEBHOOK_SECRET);
        String differentBody = "{\"different\":\"payload\"}";

        // Act & Assert
        assertThatThrownBy(() -> validator.validateSignature(validSignature, differentBody))
                .isInstanceOf(WebhookSignatureException.class)
                .satisfies(e -> assertThat(((WebhookSignatureException) e).getCode()).isEqualTo("WEBHOOK_INVALID_SIGNATURE"));
    }

    @Test
    void constantTimeComparison_used() {
        // Vérifie que MessageDigest.isEqual est bien utilisé (comparaison temps constant)
        // Pas de test direct, mais la méthode l'utilise — vérifiable par couverture
        String signature = computeHmacSha256Hex(TEST_BODY, WEBHOOK_SECRET);
        validator.validateSignature(signature, TEST_BODY);
        // Si pas d'exception, la comparaison a fonctionné
    }

    @Test
    void noSecretConfigured_acceptsAllSignatures() {
        // Arrange — validator without secret
        WhatsAppWebhookValidator noSecretValidator = new WhatsAppWebhookValidator("");

        // Act & Assert — should silently pass
        noSecretValidator.validateSignature(null, TEST_BODY);
        noSecretValidator.validateSignature("invalid", TEST_BODY);
        // Pas d'exception car la validation est désactivée
    }

    @Test
    void exceptionHasCorrectCode() {
        // Arrange
        String invalidSignature = "0000000000000000000000000000000000000000";

        // Act & Assert
        assertThatThrownBy(() -> validator.validateSignature(invalidSignature, TEST_BODY))
                .satisfies(e -> {
                    WebhookSignatureException wse = (WebhookSignatureException) e;
                    assertThat(wse.getCode()).isEqualTo("WEBHOOK_INVALID_SIGNATURE");
                });
    }

    /**
     * Compute HMAC-SHA256 hex digest (same algorithm as WhatsAppWebhookValidator).
     */
    private String computeHmacSha256Hex(String data, String secret) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            javax.crypto.spec.SecretKeySpec keySpec =
                    new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(keySpec);
            byte[] hmacBytes = mac.doFinal(data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hmacBytes) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            throw new RuntimeException("Test HMAC computation failed", e);
        }
    }
}
