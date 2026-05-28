package com.lepetitdumarche.exception;

/**
 * Exception levée quand l'API Groq retourne une erreur (rate limit, 5xx, auth).
 */
public class GroqApiException extends RuntimeException {

    public GroqApiException(String message) {
        super(message);
    }

    public GroqApiException(String message, Throwable cause) {
        super(message, cause);
    }
}
