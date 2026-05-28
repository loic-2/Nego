package com.lepetitdumarche.service;

import com.lepetitdumarche.api.dto.LlmGenerateRequest;
import com.lepetitdumarche.api.dto.LlmGenerateResponse;
import com.lepetitdumarche.domain.AuditLog;
import com.lepetitdumarche.exception.GeminiApiException;
import com.lepetitdumarche.exception.GeminiTimeoutException;
import com.lepetitdumarche.exception.PriceCircuitBreakerException;
import com.lepetitdumarche.repository.AuditLogRepository;
import com.lepetitdumarche.service.llm.GeminiApiClient;
import com.lepetitdumarche.service.llm.GroqApiClient;
import com.lepetitdumarche.service.llm.ResponseValidator;
import com.lepetitdumarche.service.llm.SystemPromptBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

/**
 * Tests d'intégration pour LLMOrchestrationService — orchestration hybride Gemini → Groq.
 * Story 2.5 — LLM Response Generation.
 */
@ExtendWith(MockitoExtension.class)
class LLMOrchestrationServiceTest {

    @Mock
    private GeminiApiClient geminiClient;

    @Mock
    private GroqApiClient groqClient;

    @Mock
    private SystemPromptBuilder promptBuilder;

    @Mock
    private ResponseValidator validator;

    @Mock
    private AuditLogRepository auditLogRepository;

    @Mock
    private RedisTemplate<String, String> redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private LLMOrchestrationService service;

    private LlmGenerateRequest validRequest;

    @BeforeEach
    void setUp() {
        service = new LLMOrchestrationService(
                geminiClient, groqClient, promptBuilder, validator,
                auditLogRepository, redisTemplate, new com.fasterxml.jackson.databind.ObjectMapper()
        );

        validRequest = LlmGenerateRequest.builder()
                .clientId("+237670123456@s.whatsapp.net")
                .vendorId("vendor_001")
                .conversationId(42L)
                .suggestedPrice(new BigDecimal("3500"))
                .maxDiscount(new BigDecimal("500"))
                .minAllowedPrice(new BigDecimal("3000"))
                .articleId("tomate_caisse")
                .articleName("Tomate (caisse)")
                .quantity(50)
                .intent("inquiry")
                .detectedLanguage("fr")
                .clientSegment("street")
                .messageHistory(Collections.emptyList())
                .build();
    }

    @Test
    void shouldRejectPriceBelowMinimum() {
        LlmGenerateRequest invalidRequest = LlmGenerateRequest.builder()
                .clientId("test")
                .vendorId("vendor_001")
                .conversationId(42L)
                .suggestedPrice(new BigDecimal("2000"))
                .maxDiscount(new BigDecimal("500"))
                .minAllowedPrice(new BigDecimal("3000"))
                .articleId("test")
                .articleName("Test")
                .intent("inquiry")
                .detectedLanguage("fr")
                .clientSegment("street")
                .messageHistory(Collections.emptyList())
                .build();

        assertThrows(PriceCircuitBreakerException.class,
                () -> service.generateResponse(invalidRequest));
    }

    @Test
    void shouldUseGeminiWhenAvailable() {
        when(promptBuilder.build(any())).thenReturn("system prompt");
        when(geminiClient.isConfigured()).thenReturn(true);
        when(geminiClient.generate(anyString(), anyString()))
                .thenReturn("{\"response_text\":\"Bonjour! 3500 FCFA\",\"warmth_level\":3,\"confidence\":0.9,\"tactics_used\":[]}");
        when(validator.isSafe(anyString(), any(), any())).thenReturn(true);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(auditLogRepository.save(any(AuditLog.class))).thenReturn(new AuditLog());

        LlmGenerateResponse response = service.generateResponse(validRequest);

        assertEquals("GEMINI", response.llmUsed());
        assertFalse(response.fallbackTriggered());
        assertTrue(response.responseText().contains("Bonjour"));
    }

    @Test
    void shouldFallbackToGroqWhenGeminiTimeout() {
        when(promptBuilder.build(any())).thenReturn("system prompt");
        when(geminiClient.isConfigured()).thenReturn(true);
        when(geminiClient.generate(anyString(), anyString()))
                .thenThrow(new GeminiTimeoutException("timeout"));
        when(groqClient.isConfigured()).thenReturn(true);
        when(groqClient.generate(anyString(), anyString()))
                .thenReturn("{\"response_text\":\"Hello! 3500 FCFA\",\"warmth_level\":2,\"confidence\":0.8,\"tactics_used\":[]}");
        when(validator.isSafe(anyString(), any(), any())).thenReturn(true);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(auditLogRepository.save(any(AuditLog.class))).thenReturn(new AuditLog());

        LlmGenerateResponse response = service.generateResponse(validRequest);

        assertEquals("GROQ", response.llmUsed());
        assertTrue(response.fallbackTriggered());
    }

    @Test
    void shouldFallbackToStaticWhenBothProvidersFail() {
        when(promptBuilder.build(any())).thenReturn("system prompt");
        when(geminiClient.isConfigured()).thenReturn(true);
        when(geminiClient.generate(anyString(), anyString()))
                .thenThrow(new GeminiApiException("error"));
        when(groqClient.isConfigured()).thenReturn(true);
        when(groqClient.generate(anyString(), anyString()))
                .thenThrow(new com.lepetitdumarche.exception.GroqApiException("error"));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(auditLogRepository.save(any(AuditLog.class))).thenReturn(new AuditLog());

        LlmGenerateResponse response = service.generateResponse(validRequest);

        assertEquals("STATIC_FALLBACK", response.llmUsed());
        assertTrue(response.fallbackTriggered());
        assertEquals("BOTH_PROVIDERS_UNAVAILABLE", response.fallbackReason());
    }

    @Test
    void shouldRejectHallucinatedResponse() {
        when(promptBuilder.build(any())).thenReturn("system prompt");
        when(geminiClient.isConfigured()).thenReturn(true);
        when(geminiClient.generate(anyString(), anyString()))
                .thenReturn("{\"response_text\":\"1500 FCFA\",\"warmth_level\":3,\"confidence\":0.9,\"tactics_used\":[]}");
        when(validator.isSafe(anyString(), any(), any())).thenReturn(false);
        when(groqClient.isConfigured()).thenReturn(true);
        when(groqClient.generate(anyString(), anyString()))
                .thenReturn("{\"response_text\":\"3500 FCFA ok\",\"warmth_level\":2,\"confidence\":0.8,\"tactics_used\":[]}");
        // Validator returns true for Groq response
        when(validator.isSafe(eq("{\"response_text\":\"3500 FCFA ok\",\"warmth_level\":2,\"confidence\":0.8,\"tactics_used\":[]}"), any(), any()))
                .thenReturn(true);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(auditLogRepository.save(any(AuditLog.class))).thenReturn(new AuditLog());

        LlmGenerateResponse response = service.generateResponse(validRequest);

        assertEquals("GROQ", response.llmUsed());
        assertTrue(response.fallbackTriggered());
    }
}
