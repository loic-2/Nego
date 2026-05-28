package com.lepetitdumarche.exception;

/**
 * Levée quand le nombre maximum de tentatives OTP (3) est dépassé.
 * Story 1.4 — AC-2 : OTP anti-bruteforce lockout.
 */
public class OtpLockedException extends RuntimeException {
    private final String vendorId;

    public OtpLockedException(String vendorId) {
        super("OTP locked for vendor: " + vendorId + " — too many attempts");
        this.vendorId = vendorId;
    }

    public String getVendorId() {
        return vendorId;
    }
}
