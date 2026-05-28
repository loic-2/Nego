package com.lepetitdumarche.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.dto.LlmGenerateRequest;
import com.lepetitdumarche.api.dto.LlmGenerateResponse;
import com.lepetitdumarche.domain.AuditLog;
import com.lepetitdumarche.exception.*;
import com.lepetitdumarche.repository.AuditLogRepository;
import com.lepetitdumarche.service.llm.GeminiApiClient;
import com.lepetitdumarche.service.llm.GroqApiClient;
import com.lepetitdumarche.service.llm.ResponseValidator;
import com.lepetitdumarche.service.llm.SystemPromptBuilder;
import com.lepetitdumarche.util.MaskingUtil;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * LLMOrchestrationService — Orchestrateur hybride Gemini → Groq (Story 2.5).
 *
 * ARCH-1: Le LLM est READ-ONLY — il ne génère JAMAIS de prix.
 * ARCH-9: Gemini Pro (primaire) → Groq Llama-3 (fallback) avec circuit-breaker.
 *
 * Flow:
 * 1. Validation pré-generation (suggestedPrice >= minAllowedPrice)
 * 2. Cache lookup (Redis, TTL 5min)
 * 3. Tentative Gemini (timeout 2.5s)
 * 4. Validation post-generation (ResponseValidator — anti-hallucination)
 * 5. Si Gemini KO → Fallback Groq (timeout 2s)
 * 6. Si Groq KO → Fallback ultime (template statique localisé)
 * 7. Cache write + Audit log
 */
@Slf4j
@Service
public class LLMOrchestrationService {

    private final GeminiApiClient geminiClient;
    private final GroqApiClient groqClient;
    private final SystemPromptBuilder promptBuilder;
    private final ResponseValidator validator;
    private final AuditLogRepository auditLogRepository;
    private final RedisTemplate<String, String> redisTemplate;
    private final ObjectMapper objectMapper;

    private final AtomicInteger geminiConsecutiveFailures = new AtomicInteger(0);
    private final AtomicInteger groqConsecutiveFailures = new AtomicInteger(0);
    private final AtomicInteger hallucinationDetected = new AtomicInteger(0);

    @Value("${llm.gemini.timeout-ms:2500}")
    private int geminiTimeoutMs;

    @Value("${llm.groq.timeout-ms:2000}")
    private int groqTimeoutMs;

    private static final int CIRCUIT_BREAKER_THRESHOLD = 3;
    private static final int CIRCUIT_BREAKER_COOLDOWN_SEC = 30;
    private static final int CACHE_TTL_MINUTES = 5;

    private volatile long geminiCircuitOpenUntil = 0;
    private volatile long groqCircuitOpenUntil = 0;

    public LLMOrchestrationService(
            GeminiApiClient geminiClient,
            GroqApiClient groqClient,
            SystemPromptBuilder promptBuilder,
            ResponseValidator validator,
            AuditLogRepository auditLogRepository,
            RedisTemplate<String, String> redisTemplate,
            ObjectMapper objectMapper) {
        this.geminiClient = geminiClient;
        this.groqClient = groqClient;
        this.promptBuilder = promptBuilder;
        this.validator = validator;
        this.auditLogRepository = auditLogRepository;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Point d'entrée unique — génère une réponse LLM avec fallback Gemini → Groq.
     *
     * @param request Contexte complet (prix, article, NLP, historique)
     * @return Réponse LLM validée et sécurisée
     * @throws PriceCircuitBreakerException si suggestedPrice < minAllowedPrice
     * @throws LLMOrchestrationException    si les deux providers sont KO
     */
    public LlmGenerateResponse generateResponse(LlmGenerateRequest request) {
        String requestId = MDC.get("requestId");

        // 1. Validation pré-generation (ARCH-1)
        validatePreGeneration(request);

        // 2. Cache lookup
        String cacheKey = buildCacheKey(request);
        LlmGenerateResponse cached = lookupCache(cacheKey);
        if (cached != null) {
            log.info("LLM_CACHE_HIT: conversationId={}", request.getConversationId());
            return cached;
        }

        // 3. Construire le prompt système
        String systemPrompt = promptBuilder.build(request);
        String userMessage = buildUserMessage(request);

        // 4. Tentative Gemini (primaire)
        LlmGenerateResponse response = null;
        String llmUsed = "NONE";
        boolean fallbackTriggered = false;
        String fallbackReason = null;

        if (isCircuitClosed("gemini") && geminiClient.isConfigured()) {
            try {
                long geminiStart = System.currentTimeMillis();
                String rawResponse = geminiClient.generate(systemPrompt, userMessage);
                long geminiLatency = System.currentTimeMillis() - geminiStart;

                if (validator.isSafe(rawResponse, request.getSuggestedPrice(), request.getMinAllowedPrice())) {
                    response = parseLlmJsonResponse(rawResponse, request, "GEMINI", geminiLatency);
                    llmUsed = "GEMINI";
                    geminiConsecutiveFailures.set(0);
                } else {
                    hallucinationDetected.incrementAndGet();
                    log.error("PRICE_HALLUCINATION_DETECTED: Gemini response blocked — conversationId={}",
                            request.getConversationId());
                    fallbackTriggered = true;
                    fallbackReason = "PRICE_HALLUCINATION_DETECTED";
                }

            } catch (GeminiTimeoutException e) {
                log.warn("GEMINI_TIMEOUT: falling back to Groq — conversationId={}", request.getConversationId());
                geminiConsecutiveFailures.incrementAndGet();
                fallbackTriggered = true;
                fallbackReason = "GEMINI_TIMEOUT";
            } catch (GeminiApiException e) {
                log.error("GEMINI_API_ERROR: {} — falling back to Groq", e.getMessage());
                geminiConsecutiveFailures.incrementAndGet();
                fallbackTriggered = true;
                fallbackReason = "GEMINI_API_ERROR";
            }

            if (geminiConsecutiveFailures.get() >= CIRCUIT_BREAKER_THRESHOLD) {
                geminiCircuitOpenUntil = System.currentTimeMillis() + CIRCUIT_BREAKER_COOLDOWN_SEC * 1000L;
                log.warn("GEMINI_CIRCUIT_OPEN: {} consecutive failures — blocked for {}s",
                        geminiConsecutiveFailures.get(), CIRCUIT_BREAKER_COOLDOWN_SEC);
            }
        }

        // 5. Fallback Groq
        if (response == null && isCircuitClosed("groq") && groqClient.isConfigured()) {
            try {
                long groqStart = System.currentTimeMillis();
                String rawResponse = groqClient.generate(systemPrompt, userMessage);
                long groqLatency = System.currentTimeMillis() - groqStart;

                if (validator.isSafe(rawResponse, request.getSuggestedPrice(), request.getMinAllowedPrice())) {
                    response = parseLlmJsonResponse(rawResponse, request, "GROQ", groqLatency);
                    llmUsed = "GROQ";
                    groqConsecutiveFailures.set(0);
                    if (!fallbackTriggered) {
                        fallbackTriggered = false;
                        fallbackReason = null;
                    }
                } else {
                    hallucinationDetected.incrementAndGet();
                    log.error("PRICE_HALLUCINATION_DETECTED: Groq response blocked — conversationId={}",
                            request.getConversationId());
                    fallbackReason = "PRICE_HALLUCINATION_DETECTED";
                }

            } catch (GroqApiException e) {
                log.error("GROQ_API_ERROR: {} — falling back to ultimate fallback", e.getMessage());
                groqConsecutiveFailures.incrementAndGet();

                if (groqConsecutiveFailures.get() >= CIRCUIT_BREAKER_THRESHOLD) {
                    groqCircuitOpenUntil = System.currentTimeMillis() + CIRCUIT_BREAKER_COOLDOWN_SEC * 1000L;
                    log.warn("GROQ_CIRCUIT_OPEN: {} consecutive failures — blocked for {}s",
                            groqConsecutiveFailures.get(), CIRCUIT_BREAKER_COOLDOWN_SEC);
                }
            }
        }

        // 6. Fallback ultime
        if (response == null) {
            log.error("LLM_CRITICAL: Both providers unavailable — using static fallback. conversationId={}",
                    request.getConversationId());
            response = buildStaticFallback(request);
            llmUsed = "STATIC_FALLBACK";
            fallbackTriggered = true;
            fallbackReason = "BOTH_PROVIDERS_UNAVAILABLE";
        }

        // 7. Cache + Audit
        if (llmUsed.equals("GEMINI") || llmUsed.equals("GROQ")) {
            cacheResponse(cacheKey, response);
        }
        auditLog(request, llmUsed, fallbackTriggered, response);

        return LlmGenerateResponse.builder()
                .conversationId(response.conversationId())
                .responseText(response.responseText())
                .warmthLevel(response.warmthLevel())
                .confidence(response.confidence())
                .llmUsed(llmUsed)
                .tacticsUsed(response.tacticsUsed())
                .generationLatencyMs(response.generationLatencyMs())
                .fallbackTriggered(fallbackTriggered)
                .fallbackReason(fallbackReason)
                .build();
    }

    private void validatePreGeneration(LlmGenerateRequest request) {
        if (request.getSuggestedPrice().compareTo(request.getMinAllowedPrice()) < 0) {
            log.error("PRICE_VALIDATION_FAILED: suggestedPrice {} < minAllowedPrice {}",
                    request.getSuggestedPrice(), request.getMinAllowedPrice());
            throw new PriceCircuitBreakerException(
                    "Suggested price below minimum allowed",
                    request.getVendorId(),
                    request.getArticleId());
        }
    }

    private String buildUserMessage(LlmGenerateRequest request) {
        return "Client wants " +
                (request.getQuantity() != null ? request.getQuantity() : "some") + " " +
                request.getArticleName() + " (" + request.getArticleId() + "). " +
                "Language: " + request.getDetectedLanguage() + ". " +
                "Segment: " + request.getClientSegment() + ". " +
                "Intent: " + request.getIntent() + ".";
    }

    private LlmGenerateResponse parseLlmJsonResponse(String rawResponse, LlmGenerateRequest request,
                                                       String llmUsed, long latencyMs) {
        try {
            String jsonPart = extractJson(rawResponse);
            JsonNode root = objectMapper.readTree(jsonPart);

            String responseText = root.path("response_text").asText(rawResponse);
            int warmthLevel = root.path("warmth_level").asInt(3);
            double confidence = root.path("confidence").asDouble(0.85);
            List<String> tactics = Collections.emptyList();
            if (root.has("tactics_used") && root.get("tactics_used").isArray()) {
                tactics = objectMapper.convertValue(
                        root.get("tactics_used"),
                        objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
            }

            return LlmGenerateResponse.builder()
                    .conversationId(request.getConversationId())
                    .responseText(responseText)
                    .warmthLevel(warmthLevel)
                    .confidence(confidence)
                    .llmUsed(llmUsed)
                    .tacticsUsed(tactics)
                    .generationLatencyMs(latencyMs)
                    .fallbackTriggered(false)
                    .fallbackReason(null)
                    .build();

        } catch (JsonProcessingException e) {
            log.warn("LLM_RESPONSE_NOT_JSON: using raw text — conversationId={}", request.getConversationId());
            return LlmGenerateResponse.builder()
                    .conversationId(request.getConversationId())
                    .responseText(rawResponse.trim())
                    .warmthLevel(3)
                    .confidence(0.7)
                    .llmUsed(llmUsed)
                    .tacticsUsed(Collections.emptyList())
                    .generationLatencyMs(latencyMs)
                    .fallbackTriggered(false)
                    .fallbackReason(null)
                    .build();
        }
    }

    private String extractJson(String response) {
        int start = response.indexOf('{');
        int end = response.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return response.substring(start, end + 1);
        }
        return response;
    }

    private LlmGenerateResponse buildStaticFallback(LlmGenerateRequest request) {
        String lang = request.getDetectedLanguage() != null ? request.getDetectedLanguage().toLowerCase() : "fr";
        String msg = switch (lang) {
            case "en" -> "Sorry, I'm experiencing technical difficulties. Could you try again in a moment?";
            case "cm" -> "Boss, ya petit problème technique. Tu peux réessayer dans un moment?";
            default -> "Désolé, je rencontre un problème technique. Pouvez-vous réessayer dans un moment ?";
        };

        return LlmGenerateResponse.builder()
                .conversationId(request.getConversationId())
                .responseText(msg)
                .warmthLevel(1)
                .confidence(0.0)
                .llmUsed("STATIC_FALLBACK")
                .tacticsUsed(Collections.emptyList())
                .generationLatencyMs(0)
                .fallbackTriggered(true)
                .fallbackReason("BOTH_PROVIDERS_UNAVAILABLE")
                .build();
    }

    private boolean isCircuitClosed(String provider) {
        long openUntil = "gemini".equals(provider) ? geminiCircuitOpenUntil : groqCircuitOpenUntil;
        return System.currentTimeMillis() >= openUntil;
    }

    private String buildCacheKey(LlmGenerateRequest request) {
        String raw = request.getClientId() + "|" + request.getArticleId() + "|"
                + request.getSuggestedPrice() + "|" + request.getIntent();
        return "llm:response:" + sha256(raw);
    }

    private LlmGenerateResponse lookupCache(String cacheKey) {
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null) {
                return objectMapper.readValue(cached, LlmGenerateResponse.class);
            }
        } catch (Exception e) {
            log.debug("CACHE_LOOKUP_ERROR: {} — continuing without cache", e.getMessage());
        }
        return null;
    }

    private void cacheResponse(String cacheKey, LlmGenerateResponse response) {
        try {
            String json = objectMapper.writeValueAsString(response);
            redisTemplate.opsForValue().set(cacheKey, json, Duration.ofMinutes(CACHE_TTL_MINUTES));
        } catch (Exception e) {
            log.debug("CACHE_WRITE_ERROR: {} — skipping cache", e.getMessage());
        }
    }

    private void auditLog(LlmGenerateRequest request, String llmUsed, boolean fallbackTriggered,
                          LlmGenerateResponse response) {
        try {
            AuditLog entry = new AuditLog();
            entry.setActionType("llm_response");
            entry.setEntityType("conversation");
            entry.setEntityId(request.getConversationId());
            entry.setVendorId(request.getVendorId());
            entry.setClientId(MaskingUtil.maskClientId(request.getClientId()));
            entry.setLlmUsed(llmUsed);
            entry.setMarginStatus(hallucinationDetected.get() == 0 ? "PASSED" : "FAILED");
            entry.setDecision(fallbackTriggered ? "FALLBACK" : "SUCCESS");
            entry.setRequestId(MDC.get("requestId"));
            entry.setCreatedAt(LocalDateTime.now());
            auditLogRepository.save(entry);
        } catch (Exception e) {
            log.warn("AUDIT_LOG_WRITE_ERROR: {}", e.getMessage());
        }
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
