package com.lepetitdumarche.exception;

/**
 * Exception levée quand l'orchestrateur LLM ne peut pas générer de réponse
 * (les deux providers Gemini et Groq sont KO).
 */
public class LLMOrchestrationException extends RuntimeException {

    public LLMOrchestrationException(String message) {
        super(message);
    }

    public LLMOrchestrationException(String message, Throwable cause) {
        super(message, cause);
    }
}
