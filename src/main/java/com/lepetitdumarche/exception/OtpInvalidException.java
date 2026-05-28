package com.lepetitdumarche.exception;

/**
 * Levée quand le code OTP fourni ne correspond pas à celui stocké.
 * Story 1.4 — AC-2 : OTP verification flow.
 */
public class OtpInvalidException extends RuntimeException {
    private final String vendorId;
    private final int remainingAttempts;

    public OtpInvalidException(String vendorId, int remainingAttempts) {
        super("Invalid OTP for vendor: " + vendorId + ", remaining attempts: " + remainingAttempts);
        this.vendorId = vendorId;
        this.remainingAttempts = remainingAttempts;
    }

    public String getVendorId() {
        return vendorId;
    }

    public int getRemainingAttempts() {
        return remainingAttempts;
    }
}
