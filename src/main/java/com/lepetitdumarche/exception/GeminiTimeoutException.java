package com.lepetitdumarche.exception;

/**
 * Levée quand l'appel à l'API Gemini dépasse le timeout configuré (2s).
 * Le pipeline NLP doit alors basculer sur le fallback local.
 */
public class GeminiTimeoutException extends RuntimeException {
    public GeminiTimeoutException(String message) {
        super(message);
    }

    public GeminiTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
