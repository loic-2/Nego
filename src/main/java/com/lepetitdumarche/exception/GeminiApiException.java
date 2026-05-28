package com.lepetitdumarche.exception;

/**
 * Levée quand l'API Gemini retourne une erreur générique (HTTP 4xx/5xx hors rate limit).
 * Le pipeline NLP doit alors basculer sur le fallback local.
 */
public class GeminiApiException extends RuntimeException {
    public GeminiApiException(String message) {
        super(message);
    }

    public GeminiApiException(String message, Throwable cause) {
        super(message, cause);
    }
}
