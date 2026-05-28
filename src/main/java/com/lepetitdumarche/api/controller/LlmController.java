package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.ApiError;
import com.lepetitdumarche.api.dto.ApiResponse;
import com.lepetitdumarche.api.dto.LlmGenerateRequest;
import com.lepetitdumarche.api.dto.LlmGenerateResponse;
import com.lepetitdumarche.exception.GeminiApiException;
import com.lepetitdumarche.exception.GroqApiException;
import com.lepetitdumarche.exception.LLMOrchestrationException;
import com.lepetitdumarche.exception.PriceCircuitBreakerException;
import com.lepetitdumarche.service.LLMOrchestrationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * LlmController — Endpoint de génération de réponse LLM (Story 2.5).
 *
 * POST /api/v1/llm/generate — appelé par n8n APRÈS /negotiate.
 * Remplace le LLM Stub (Nœud 11) du workflow n8n nego-full-pipeline.json.
 *
 * ARCH-1: Ce contrôleur ne modifie JAMAIS un prix — il délègue tout à LLMOrchestrationService.
 * ARCH-9: Orchestration hybride Gemini → Groq avec circuit-breaker.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/llm")
@RequiredArgsConstructor
public class LlmController {

    private final LLMOrchestrationService llmOrchestrationService;

    /**
     * Génère une réponse LLM négociée avec adaptation de tonalité.
     *
     * Request:  { clientId, vendorId, conversationId, suggestedPrice, maxDiscount,
     *             minAllowedPrice, articleId, articleName, quantity, intent,
     *             detectedLanguage, clientSegment, messageHistory }
     * Response 200: LlmGenerateResponse avec responseText, warmthLevel, llmUsed
     * Response 400: PRICING_CIRCUIT_BREAKER si prix invalide
     * Response 500: LLM_ORCHESTRATION_ERROR si les deux providers sont KO
     */
    @PostMapping("/generate")
    public ResponseEntity<ApiResponse<LlmGenerateResponse>> generate(
            @Valid @RequestBody LlmGenerateRequest request) {

        String requestId = MDC.get("requestId");
        log.info("LLM_GENERATE_REQUEST: conversationId={}, articleId={}, intent={}, lang={}, segment={}",
                request.getConversationId(),
                request.getArticleId(),
                request.getIntent(),
                request.getDetectedLanguage(),
                request.getClientSegment());

        try {
            LlmGenerateResponse response = llmOrchestrationService.generateResponse(request);

            log.info("LLM_GENERATE_SUCCESS: conversationId={}, llmUsed={}, latency={}ms, fallback={}",
                    request.getConversationId(),
                    response.llmUsed(),
                    response.generationLatencyMs(),
                    response.fallbackTriggered());

            return ResponseEntity.ok(ApiResponse.success(response, requestId));

        } catch (PriceCircuitBreakerException e) {
            log.error("LLM_GENERATE_ERROR: Price validation failed — {}", e.getMessage());
            return ResponseEntity.badRequest()
                    .body(ApiResponse.error(new ApiError(
                            "PRICING_CIRCUIT_BREAKER",
                            "Price violates vendor margin protection",
                            "Désolé, ce prix n'est pas possible"), requestId));

        } catch (LLMOrchestrationException e) {
            log.error("LLM_GENERATE_ERROR: Orchestration failed — {}", e.getMessage());
            return ResponseEntity.internalServerError()
                    .body(ApiResponse.error(new ApiError(
                            "LLM_ORCHESTRATION_ERROR",
                            "LLM service temporarily unavailable",
                            "Désolé, le service est momentanément indisponible"), requestId));

        } catch (GeminiApiException | GroqApiException e) {
            log.error("LLM_GENERATE_ERROR: Provider error — {}", e.getMessage());
            return ResponseEntity.internalServerError()
                    .body(ApiResponse.error(new ApiError(
                            "LLM_PROVIDER_ERROR",
                            "LLM provider error — please retry",
                            "Désolé, une erreur est survenue. Réessayez dans un moment."), requestId));

        } catch (Exception e) {
            log.error("LLM_GENERATE_ERROR: Unexpected — {}", e.getMessage(), e);
            return ResponseEntity.internalServerError()
                    .body(ApiResponse.error(new ApiError(
                            "INTERNAL_ERROR",
                            "An unexpected error occurred",
                            "Désolé, une erreur inattendue est survenue"), requestId));
        }
    }
}
