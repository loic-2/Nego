package com.lepetitdumarche.exception;

/**
 * Levée quand le vendeur dépasse la limite de 3 requêtes OTP par fenêtre de 10 minutes.
 * Story 1.4 — AC-2 : OTP anti-bruteforce request rate limiting.
 */
public class OtpRateLimitExceededException extends RuntimeException {
    private final String vendorId;

    public OtpRateLimitExceededException(String vendorId) {
        super("OTP request rate limit exceeded for vendor: " + vendorId);
        this.vendorId = vendorId;
    }

    public String getVendorId() {
        return vendorId;
    }
}
