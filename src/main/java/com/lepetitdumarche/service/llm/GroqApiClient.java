package com.lepetitdumarche.service.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.exception.GroqApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;

/**
 * Client Groq via REST API (compatible OpenAI).
 * Story 2.5 — LLM Response Generation.
 *
 * Groq ne fournit pas de SDK Java officiel. On utilise Spring RestClient
 * (inclus dans Spring Boot 3.x) pour appeler l'API REST Groq directement.
 *
 * Format de requête: OpenAI chat/completions
 * Modèle: llama-3.3-70b-versatile (ultra-rapide, <500ms)
 */
@Slf4j
public class GroqApiClient {

    private final RestClient restClient;
    private final String apiKey;
    private final String model;
    private final int timeoutMs;
    private final ObjectMapper objectMapper;

    public GroqApiClient(RestClient restClient, String apiKey, String model, int timeoutMs) {
        this.restClient = restClient;
        this.apiKey = apiKey;
        this.model = model;
        this.timeoutMs = timeoutMs;
        this.objectMapper = new ObjectMapper();
    }

    /**
     * Génère une réponse via Groq API (format OpenAI-compatible).
     *
     * @param systemPrompt Prompt système complet
     * @param userMessage  Message utilisateur formaté (contexte + input)
     * @return Texte brut de la réponse LLM
     * @throws GroqApiException si erreur API
     */
    public String generate(String systemPrompt, String userMessage) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new GroqApiException("GROQ_API_KEY not configured");
        }

        long startTime = System.currentTimeMillis();

        try {
            Map<String, Object> requestBody = Map.of(
                    "model", model,
                    "messages", List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content", userMessage)
                    ),
                    "temperature", 0.7,
                    "max_tokens", 500
            );

            JsonNode response = restClient.post()
                    .uri("/chat/completions")
                    .header("Authorization", "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> {
                        byte[] body = res.getBody().readAllBytes();
                        String bodyStr = new String(body);
                        log.error("GROQ_ERROR: status={}, body={}", res.getStatusCode(), bodyStr);
                        throw new GroqApiException("Groq API error: " + res.getStatusCode() + " — " + bodyStr);
                    })
                    .body(JsonNode.class);

            String text = response.at("/choices/0/message/content").asText();
            long elapsed = System.currentTimeMillis() - startTime;

            if (text == null || text.isBlank()) {
                throw new GroqApiException("Groq returned empty response");
            }

            int tokensOut = response.at("/usage/completion_tokens").asInt(0);
            log.info("GROQ_SUCCESS: model={}, latency={}ms, tokensOut={}", model, elapsed, tokensOut);

            return text;

        } catch (ResourceAccessException e) {
            long elapsed = System.currentTimeMillis() - startTime;
            if (e.getCause() instanceof SocketTimeoutException) {
                log.warn("GROQ_TIMEOUT: model={}, timeout={}ms, elapsed={}ms", model, timeoutMs, elapsed);
                throw new GroqApiException("Groq timeout after " + timeoutMs + "ms", e);
            }
            throw new GroqApiException("Groq connection error: " + e.getMessage(), e);
        } catch (GroqApiException e) {
            throw e;
        } catch (Exception e) {
            throw new GroqApiException("Groq unexpected error: " + e.getMessage(), e);
        }
    }

    /**
     * Vérifie si le client Groq est configuré.
     */
    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }
}
