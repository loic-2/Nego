package com.lepetitdumarche.exception;

/**
 * Levée quand l'OTP demandé a expiré (TTL 5min dépassé ou clé Redis absente).
 * Story 1.4 — AC-2 : OTP verification flow.
 */
public class OtpExpiredException extends RuntimeException {
    private final String vendorId;

    public OtpExpiredException(String vendorId) {
        super("OTP expired for vendor: " + vendorId);
        this.vendorId = vendorId;
    }

    public String getVendorId() {
        return vendorId;
    }
}
