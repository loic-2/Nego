package com.lepetitdumarche.config;

import com.lepetitdumarche.service.llm.GeminiApiClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configuration Spring pour le client Gemini (Google GenAI SDK).
 * Story 2.5 — LLM Response Generation.
 */
@Slf4j
@Configuration
public class GeminiClientConfig {

    @Value("${llm.gemini.api-key:}")
    private String apiKey;

    @Value("${llm.gemini.model:gemini-2.5-flash}")
    private String model;

    @Value("${llm.gemini.timeout-ms:2500}")
    private int timeoutMs;

    @Bean
    public GeminiApiClient geminiApiClient() {
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("GEMINI_API_KEY non configurée — le client Gemini sera indisponible");
        } else {
            log.info("GeminiApiClient initialisé — modèle={}, timeout={}ms", model, timeoutMs);
        }
        return new GeminiApiClient(apiKey, model, timeoutMs);
    }
}
