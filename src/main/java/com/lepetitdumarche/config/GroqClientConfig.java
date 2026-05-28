package com.lepetitdumarche.config;

import com.lepetitdumarche.service.llm.GroqApiClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Configuration Spring pour le client Groq (REST API — pas de SDK Java officiel).
 * Story 2.5 — LLM Response Generation.
 *
 * Utilise Spring RestClient (inclus dans Spring Boot 3.x) pour appeler
 * l'API REST Groq au format OpenAI-compatible.
 */
@Slf4j
@Configuration
public class GroqClientConfig {

    @Value("${llm.groq.api-key:}")
    private String apiKey;

    @Value("${llm.groq.model:llama-3.3-70b-versatile}")
    private String model;

    @Value("${llm.groq.timeout-ms:2000}")
    private int timeoutMs;

    @Value("${llm.groq.base-url:https://api.groq.com/openai/v1}")
    private String baseUrl;

    @Bean
    public GroqApiClient groqApiClient(RestClient.Builder restClientBuilder) {
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("GROQ_API_KEY non configurée — le client Groq sera indisponible");
        } else {
            log.info("GroqApiClient initialisé — modèle={}, timeout={}ms", model, timeoutMs);
        }

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMs / 2);
        factory.setReadTimeout(timeoutMs);

        RestClient restClient = restClientBuilder
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();

        return new GroqApiClient(restClient, apiKey, model, timeoutMs);
    }
}
