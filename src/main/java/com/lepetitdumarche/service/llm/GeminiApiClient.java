package com.lepetitdumarche.service.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.exception.GeminiApiException;
import com.lepetitdumarche.exception.GeminiTimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;

/**
 * Client Gemini via REST API (même pattern que GeminiNlpClient de Story 2.3).
 * Story 2.5 — LLM Response Generation.
 *
 * Utilise l'API REST Gemini standard avec RestClient.
 * Modèle: gemini-2.5-flash (rapide, multilingue, économique — 1-2s).
 *
 * NOTE: Le SDK Google GenAI (com.google.genai:google-genai) est disponible
 * mais le pattern REST est plus cohérent avec la codebase existante.
 * Migration vers le SDK envisageable en Phase 2 si besoin de streaming/function calling.
 */
@Slf4j
public class GeminiApiClient {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;
    private final int timeoutMs;
    private final String geminiUrl;

    public GeminiApiClient(String apiKey, String model, int timeoutMs) {
        this.apiKey = apiKey;
        this.model = model;
        this.timeoutMs = timeoutMs;
        this.objectMapper = new ObjectMapper();
        this.geminiUrl = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent";

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMs / 2);
        factory.setReadTimeout(timeoutMs);

        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .build();
    }

    /**
     * Génère une réponse via Gemini API.
     *
     * @param systemPrompt Prompt système complet
     * @param userMessage  Message utilisateur formaté (contexte + input)
     * @return Texte brut de la réponse LLM
     * @throws GeminiTimeoutException si délai > timeoutMs
     * @throws GeminiApiException     si erreur API
     */
    public String generate(String systemPrompt, String userMessage) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new GeminiApiException("GEMINI_API_KEY not configured");
        }

        long startTime = System.currentTimeMillis();
        Exception lastException = null;

        // 1 retry on timeout/rate-limit with 500ms backoff (AC-3)
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                if (attempt > 1) {
                    log.warn("GEMINI_RETRY: attempt {}", attempt);
                    try { Thread.sleep(500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                }

                String response = executeRequest(systemPrompt, userMessage);
                long elapsed = System.currentTimeMillis() - startTime;

                // Parser la réponse Gemini
                JsonNode root = objectMapper.readTree(response);
                JsonNode candidates = root.path("candidates");
                if (!candidates.isArray() || candidates.isEmpty()) {
                    String blockReason = root.path("promptFeedback").path("blockReason").asText("unknown");
                    throw new GeminiApiException("Gemini returned no candidates — blocked: " + blockReason);
                }

                String text = candidates.get(0).path("content").path("parts").get(0).path("text").asText();
                if (text == null || text.isBlank()) {
                    throw new GeminiApiException("Gemini returned empty response text");
                }

                int tokensOut = root.path("usageMetadata").path("candidatesTokenCount").asInt(0);
                log.info("GEMINI_SUCCESS: model={}, latency={}ms, tokensOut={}", model, elapsed, tokensOut);
                return text;

            } catch (GeminiApiException e) {
                lastException = e;
                if (attempt == 1 && e.getMessage() != null && e.getMessage().contains("RATE_LIMITED")) {
                    log.warn("GEMINI_RATE_LIMITED: retrying after 500ms");
                    continue;
                }
                throw e;
            } catch (ResourceAccessException e) {
                lastException = e;
                if (attempt == 1 && e.getCause() instanceof SocketTimeoutException) {
                    log.warn("GEMINI_TIMEOUT: retrying after 500ms");
                    continue;
                }
                long elapsed = System.currentTimeMillis() - startTime;
                if (e.getCause() instanceof SocketTimeoutException) {
                    log.warn("GEMINI_TIMEOUT: model={}, timeout={}ms, elapsed={}ms (final)", model, timeoutMs, elapsed);
                    throw new GeminiTimeoutException("Gemini timeout after " + timeoutMs + "ms", e);
                }
                throw new GeminiApiException("Gemini inaccessible: " + e.getMessage(), e);
            } catch (JsonProcessingException e) {
                throw new GeminiApiException("Gemini response parse error: " + e.getMessage(), e);
            } catch (Exception e) {
                log.error("Gemini unexpected error", e);
                throw new GeminiApiException("Gemini unexpected error: " + e.getMessage(), e);
            }
        }

        // Exhausted retries
        log.warn("GEMINI_RETRY_EXHAUSTED: both attempts failed");
        throw new GeminiTimeoutException("Gemini timeout after retries");
    }

    /**
     * Exécute la requête HTTP vers Gemini et retourne le body brut.
     */
    private String executeRequest(String systemPrompt, String userMessage) {
        Map<String, Object> systemPart = Map.of(
                "role", "user",
                "parts", List.of(Map.of("text", systemPrompt))
        );
        Map<String, Object> userPart = Map.of(
                "role", "user",
                "parts", List.of(Map.of("text", userMessage))
        );
        Map<String, Object> requestBody = Map.of(
                "contents", List.of(systemPart, userPart),
                "generationConfig", Map.of("temperature", 0.7, "maxOutputTokens", 500, "topP", 0.95)
        );

        try {
            String jsonBody = objectMapper.writeValueAsString(requestBody);
            return restClient.post()
                    .uri(geminiUrl + "?key=" + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(jsonBody)
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, (req, res) -> {
                        byte[] body = res.getBody().readAllBytes();
                        String bodyStr = new String(body);
                        if (res.getStatusCode().value() == 429) {
                            throw new GeminiApiException("GEMINI_RATE_LIMITED: " + bodyStr);
                        }
                        throw new GeminiApiException("Gemini HTTP " + res.getStatusCode() + ": " + bodyStr);
                    })
                    .onStatus(HttpStatusCode::is5xxServerError, (req, res) -> {
                        byte[] body = res.getBody().readAllBytes();
                        throw new GeminiApiException("Gemini server error: " + new String(body));
                    })
                    .body(String.class);
        } catch (JsonProcessingException e) {
            throw new GeminiApiException("Gemini request serialization error: " + e.getMessage(), e);
        } catch (GeminiApiException e) {
            throw e;
        } catch (ResourceAccessException e) {
            throw e;
        } catch (Exception e) {
            throw new GeminiApiException("Gemini unexpected error: " + e.getMessage(), e);
        }
    }

    /**
     * Vérifie si le client Gemini est configuré.
     */
    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }
}
