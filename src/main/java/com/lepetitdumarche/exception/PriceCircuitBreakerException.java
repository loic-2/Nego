package com.lepetitdumarche.exception;

/**
 * PriceCircuitBreakerException — levée si suggestedPrice < minAllowedPrice.
 *
 * NFR-9: ZÉRO hallucination tolérée. Ce circuit-breaker est NON-CONTOURNABLE.
 * Le message d'exception NE DOIT JAMAIS contenir de valeurs de prix (NFR-14).
 */
public class PriceCircuitBreakerException extends RuntimeException {

    private final String articleId;
    private final String vendorId;
    private final String marginStatus;

    public PriceCircuitBreakerException(String message, String vendorId, String articleId) {
        super(message);
        this.vendorId = vendorId;
        this.articleId = articleId;
        this.marginStatus = "BELOW_MIN";
    }

    public String getArticleId() {
        return articleId;
    }

    public String getVendorId() {
        return vendorId;
    }

    public String getMarginStatus() {
        return marginStatus;
    }
}
