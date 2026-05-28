package com.lepetitdumarche.service.webhook;

import com.lepetitdumarche.exception.WebhookSignatureException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * WhatsAppWebhookValidator — Validation HMAC-SHA256 des webhooks WhatsApp (Story 1.4 AC-5).
 *
 * NFR-11 : Verify authentic vendor account via webhook signature.
 * Utilise le header X-Hub-Signature-256 pour valider l'authenticité.
 * Comparaison en temps constant (MessageDigest.isEqual) pour prévenir timing attacks.
 */
@Slf4j
@Service
public class WhatsAppWebhookValidator {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String SIGNATURE_HEADER = "X-Hub-Signature-256";
    private static final String SHA256_PREFIX = "sha256=";

    private final SecretKeySpec secretKeySpec;

    public WhatsAppWebhookValidator(@Value("${webhook.whatsapp.secret:}") String webhookSecret) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            log.warn("WHATSAPP_WEBHOOK_SECRET not configured — webhook validation disabled");
            this.secretKeySpec = null;
        } else {
            this.secretKeySpec = new SecretKeySpec(
                    webhookSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
        }
    }

    /**
     * Validate the WhatsApp webhook signature.
     *
     * @param signatureHeader the value of X-Hub-Signature-256 header
     * @param requestBody     the raw request body
     * @throws WebhookSignatureException if signature is missing or invalid
     */
    public void validateSignature(String signatureHeader, String requestBody) {
        if (secretKeySpec == null) {
            log.warn("Webhook validation disabled — WHATSAPP_WEBHOOK_SECRET not configured");
            return;
        }

        if (signatureHeader == null || signatureHeader.isBlank()) {
            log.warn("Webhook validation failed — missing signature header");
            throw new WebhookSignatureException("WEBHOOK_MISSING_SIGNATURE",
                    "Signature header X-Hub-Signature-256 is missing");
        }

        String expectedSignature = computeHmacSha256(requestBody);
        String providedSignature = signatureHeader;

        // Strip "sha256=" prefix if present (WhatsApp Business API format)
        if (providedSignature.startsWith(SHA256_PREFIX)) {
            providedSignature = providedSignature.substring(SHA256_PREFIX.length());
        }

        // Constant-time comparison to prevent timing attacks
        if (!MessageDigest.isEqual(
                expectedSignature.getBytes(StandardCharsets.UTF_8),
                providedSignature.getBytes(StandardCharsets.UTF_8))) {
            log.warn("Webhook validation failed — invalid signature");
            throw new WebhookSignatureException("WEBHOOK_INVALID_SIGNATURE",
                    "Webhook signature does not match computed value");
        }

        log.debug("Webhook signature validated successfully");
    }

    /**
     * Compute HMAC-SHA256 hex digest of the request body.
     */
    private String computeHmacSha256(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(secretKeySpec);
            byte[] hmacBytes = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hmacBytes) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (java.security.NoSuchAlgorithmException | java.security.InvalidKeyException e) {
            log.error("HMAC configuration error: algorithm={}", HMAC_ALGORITHM, e);
            throw new RuntimeException("HMAC configuration error: " + e.getMessage(), e);
        }
    }
}
