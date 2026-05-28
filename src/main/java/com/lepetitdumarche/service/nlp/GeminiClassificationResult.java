package com.lepetitdumarche.service.nlp;

/**
 * Résultat de classification par Gemini : intention, langue, segment, confiance.
 */
public record GeminiClassificationResult(
        String intent,
        String language,
        String segment,
        double confidence
) {
    private static final String[] VALID_INTENTS = {"inquiry", "negotiation", "confirmation", "confusion", "cancellation", "unknown"};
    private static final String[] VALID_LANGUAGES = {"fr", "cm", "en"};
    private static final String[] VALID_SEGMENTS = {"street", "b2b", "youth"};

    public GeminiClassificationResult {
        if (intent == null || !isValid(intent, VALID_INTENTS)) {
            intent = "unknown";
        }
        if (language == null || !isValid(language, VALID_LANGUAGES)) {
            language = "fr";
        }
        if (segment == null || !isValid(segment, VALID_SEGMENTS)) {
            segment = "street";
        }
        if (confidence < 0.0 || confidence > 1.0) {
            confidence = 0.5;
        }
    }

    private static boolean isValid(String value, String[] validValues) {
        for (String v : validValues) {
            if (v.equals(value)) return true;
        }
        return false;
    }
}
