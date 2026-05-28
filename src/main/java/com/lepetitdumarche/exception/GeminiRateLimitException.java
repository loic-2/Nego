package com.lepetitdumarche.exception;

/**
 * Levée quand l'API Gemini retourne HTTP 429 (rate limit).
 * Le pipeline NLP doit alors basculer sur le fallback local.
 */
public class GeminiRateLimitException extends RuntimeException {
    public GeminiRateLimitException(String message) {
        super(message);
    }
}
