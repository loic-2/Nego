package com.lepetitdumarche.exception;

/**
 * Levée quand la signature du webhook WhatsApp est invalide ou absente.
 * Story 1.4 — AC-5 : NFR-11 WhatsApp webhook validation.
 */
public class WebhookSignatureException extends RuntimeException {
    private final String code;

    public WebhookSignatureException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
