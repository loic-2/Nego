package com.lepetitdumarche.service.nlp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.exception.GeminiApiException;
import com.lepetitdumarche.exception.GeminiRateLimitException;
import com.lepetitdumarche.exception.GeminiTimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.util.Map;

/**
 * Client HTTP pour l'API Gemini de Google — classification NLP (intent, langue, segment).
 *
 * Appelle Gemini Pro avec un prompt few-shot Camfranglais. Timeout 2s.
 * En cas d'échec (timeout, rate-limit, erreur API), le service appelant
 * doit basculer sur {@link LocalFallbackClassifier}.
 */
@Component
@Slf4j
public class GeminiNlpClient {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final LocalFallbackClassifier fallbackClassifier;
    private final String apiKey;
    private final String geminiUrl;

    public GeminiNlpClient(
            @Value("${gemini.api.key:}") String apiKey,
            @Value("${gemini.api.url:https://generativelanguage.googleapis.com/v1beta/models/gemini-pro:generateContent}") String geminiUrl,
            @Value("${gemini.api.timeout:2000}") int timeoutMs,
            ObjectMapper objectMapper) {
        this.apiKey = apiKey;
        this.geminiUrl = geminiUrl;
        this.objectMapper = objectMapper;
        this.fallbackClassifier = new LocalFallbackClassifier();

        ClientHttpRequestFactory factory = createRequestFactory(timeoutMs);
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .build();
    }

    private ClientHttpRequestFactory createRequestFactory(int timeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMs / 2);
        factory.setReadTimeout(timeoutMs);
        return factory;
    }

    /**
     * Appelle Gemini pour classifier le message.
     *
     * @param message      texte brut du message client
     * @param languageHint indice de langue du STT (optionnel)
     * @return résultat de classification Gemini
     * @throws GeminiTimeoutException  si timeout >2s
     * @throws GeminiRateLimitException si HTTP 429
     * @throws GeminiApiException      si autre erreur API
     */
    public GeminiClassificationResult classify(String message, String languageHint) {
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("GEMINI_API_KEY non configurée — utilisation du fallback local");
            return fallbackClassifier.classifyLocal(message);
        }

        try {
            String prompt = buildPrompt(message, languageHint);
            String requestBody = buildRequestBody(prompt);

            String response = restClient.post()
                    .uri(geminiUrl + "?key=" + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, (req, res) -> {
                        if (res.getStatusCode().value() == 429) {
                            throw new GeminiRateLimitException(
                                    "Gemini rate limit atteint (HTTP 429)");
                        }
                        byte[] body = res.getBody().readAllBytes();
                        throw new GeminiApiException(
                                "Gemini API erreur HTTP " + res.getStatusCode() + ": " + new String(body));
                    })
                    .onStatus(HttpStatusCode::is5xxServerError, (req, res) -> {
                        byte[] body = res.getBody().readAllBytes();
                        throw new GeminiApiException(
                                "Gemini API erreur serveur HTTP " + res.getStatusCode() + ": " + new String(body));
                    })
                    .body(String.class);

            if (response == null || response.isBlank()) {
                log.warn("Gemini a retourné une réponse vide");
                throw new GeminiApiException("Réponse vide de l'API Gemini");
            }

            return parseResponse(response);

        } catch (GeminiRateLimitException | GeminiApiException e) {
            throw e; // déjà wrappé, on relance tel quel
        } catch (ResourceAccessException e) {
            if (e.getCause() instanceof SocketTimeoutException) {
                throw new GeminiTimeoutException("Gemini API timeout (>2s)", e);
            }
            throw new GeminiApiException("Gemini API inaccessible : " + e.getMessage(), e);
        } catch (Exception e) {
            log.error("Erreur inattendue lors de l'appel Gemini", e);
            throw new GeminiApiException("Erreur Gemini inattendue : " + e.getMessage(), e);
        }
    }

    /**
     * Construit le prompt few-shot Camfranglais pour la classification.
     */
    private String buildPrompt(String message, String languageHint) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are an NLP classifier for WhatsApp commerce messages in Cameroon.\n\n");
        sb.append("TASK: Given a customer message, classify:\n");
        sb.append("1. INTENT: inquiry | negotiation | confirmation | confusion | cancellation | unknown\n");
        sb.append("2. LANGUAGE: fr (French) | cm (Camfranglais) | en (English/Pidgin)\n");
        sb.append("3. CLIENT_SEGMENT: street | b2b | youth\n\n");

        sb.append("CLASSIFICATION RULES:\n");
        sb.append("- inquiry: Asking about price or availability (\"Combien?\", \"C'est dispo?\", \"Price for...\")\n");
        sb.append("- negotiation: Bargaining (\"C'est trop cher\", \"Peux-tu baisser?\", \"Last price?\")\n");
        sb.append("- confirmation: Agreeing (\"D'accord\", \"Ok je prends\", \"Je valide\", \"I go take am\")\n");
        sb.append("- confusion: Not understanding (\"Comprends pas\", \"Comment?\", \"Hein?\", \"Which one?\")\n");
        sb.append("- cancellation: Refusing (\"Laisse tomber\", \"Trop cher\", \"Plus intéressé\", \"No\")\n");
        sb.append("- unknown: None of above or unclear\n\n");

        sb.append("EXAMPLES:\n");
        sb.append("\"Combien pour 50 tomates?\" → {\"intent\":\"inquiry\",\"language\":\"fr\",\"segment\":\"street\",\"confidence\":0.95}\n");
        sb.append("\"Boss la tomate la c'est how much?\" → {\"intent\":\"inquiry\",\"language\":\"cm\",\"segment\":\"street\",\"confidence\":0.90}\n");
        sb.append("\"Trop cher, laisse à 3500\" → {\"intent\":\"negotiation\",\"language\":\"cm\",\"segment\":\"street\",\"confidence\":0.92}\n");
        sb.append("\"D'accord je prends 3 sacs\" → {\"intent\":\"confirmation\",\"language\":\"fr\",\"segment\":\"b2b\",\"confidence\":0.93}\n");
        sb.append("\"Je comprends pas ton prix la\" → {\"intent\":\"confusion\",\"language\":\"cm\",\"segment\":\"street\",\"confidence\":0.88}\n");
        sb.append("\"Laisse tomber c'est trop\" → {\"intent\":\"cancellation\",\"language\":\"fr\",\"segment\":\"street\",\"confidence\":0.91}\n");
        sb.append("\"I wan buy 10 for 2000\" → {\"intent\":\"inquiry\",\"language\":\"en\",\"segment\":\"street\",\"confidence\":0.89}\n");
        sb.append("\"Tu peux me faire un devis pour 100 unités?\" → {\"intent\":\"inquiry\",\"language\":\"fr\",\"segment\":\"b2b\",\"confidence\":0.94}\n");
        sb.append("\"Ayy! ça dit quoi pour la came?\" → {\"intent\":\"inquiry\",\"language\":\"cm\",\"segment\":\"youth\",\"confidence\":0.85}\n\n");

        if (languageHint != null && !languageHint.isBlank()) {
            sb.append("STT language hint: ").append(languageHint).append("\n");
        }

        sb.append("Classify this message. Respond in JSON ONLY:\n");
        sb.append("\"").append(message).append("\"\n");

        return sb.toString();
    }

    /**
     * Construit le body JSON pour l'API Gemini.
     */
    private String buildRequestBody(String prompt) {
        // Construction manuelle pour éviter dépendance à une librairie Gemini
        String escapedPrompt = prompt
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n");
        return "{\"contents\":[{\"parts\":[{\"text\":\"" + escapedPrompt + "\"}]}]}";
    }

    /**
     * Parse la réponse JSON de Gemini en {@link GeminiClassificationResult}.
     */
    GeminiClassificationResult parseResponse(String responseBody) {
        try {
            JsonNode root = objectMapper.readTree(responseBody);

            // Format réponse Gemini: {"candidates":[{"content":{"parts":[{"text":"{...}"}]}}]}
            JsonNode textNode = root.path("candidates").path(0)
                    .path("content").path("parts").path(0).path("text");

            if (textNode.isMissingNode()) {
                log.warn("Réponse Gemini sans texte utilisable : {}", responseBody);
                throw new GeminiApiException("Format de réponse Gemini invalide");
            }

            String text = textNode.asText();
            // Nettoyer les backticks éventuels (```json ... ```)
            text = text.replaceAll("```json\\s*", "").replaceAll("```\\s*", "").trim();

            JsonNode classification = objectMapper.readTree(text);

            String intent = classification.path("intent").asText("unknown");
            String language = classification.path("language").asText("fr");
            String segment = classification.path("segment").asText("street");
            double confidence = classification.path("confidence").asDouble(0.5);

            return new GeminiClassificationResult(intent, language, segment, confidence);

        } catch (GeminiApiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Erreur parsing réponse Gemini : {} — raw: {}", e.getMessage(), responseBody);
            throw new GeminiApiException("Impossible de parser la réponse Gemini : " + e.getMessage(), e);
        }
    }
}
