package com.lepetitdumarche.exception;

/**
 * VendorNotFoundException — levée si le vendeur est introuvable.
 *
 * Distinct de ArticleNotFoundException (F-2 code review Story 1.2).
 * HTTP 404 avec error.code = VENDOR_NOT_FOUND.
 */
public class VendorNotFoundException extends RuntimeException {

    private final String vendorId;

    public VendorNotFoundException(String vendorId) {
        super("Vendor not found: vendorId=" + vendorId);
        this.vendorId = vendorId;
    }

    public String getVendorId() {
        return vendorId;
    }
}
