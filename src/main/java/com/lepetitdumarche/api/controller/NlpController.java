package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.ApiError;
import com.lepetitdumarche.api.dto.ApiResponse;
import com.lepetitdumarche.api.dto.NlpExtractionData;
import com.lepetitdumarche.api.dto.NlpExtractionRequest;
import com.lepetitdumarche.exception.ConversationNotFoundException;
import com.lepetitdumarche.service.NlpExtractionService;
import com.lepetitdumarche.util.MaskingUtil;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * NlpController — extraction NLP (FR-3, Story 2.3).
 *
 * POST /api/v1/nlp/extract — appelé par n8n après réception du message
 * (Story 2.2) et avant le pricing (Story 1.2). Extrait article, quantité,
 * intention, langue et segment client du texte brut.
 *
 * Sécurité : protégé par OTP comme tous les endpoints /api/v1/* (Story 1.4).
 * Rate limiting : déjà actif via RateLimitingFilter (100 req/min).
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/v1/nlp")
@RequiredArgsConstructor
public class NlpController {

    private final NlpExtractionService nlpExtractionService;

    /**
     * POST /api/v1/nlp/extract
     *
     * Extrait les informations structurées (article, quantité, intention, langue,
     * segment) du message brut client.
     *
     * Si l'extraction échoue (article inconnu, message incompréhensible),
     * needsClarification=true et un clarificationMessage localisé est retourné.
     *
     * Request: { message, clientId, vendorId, conversationId, detectedLanguageHint? }
     * Response 200: NlpExtractionData avec les résultats ou needsClarification
     * Response 400: Validation error (champs requis manquants)
     * Response 404: Conversation introuvable
     */
    @PostMapping("/extract")
    public ResponseEntity<ApiResponse<NlpExtractionData>> extractIntent(
            @Valid @RequestBody NlpExtractionRequest request) {

        String requestId = MDC.get("requestId");
        if (requestId == null) {
            requestId = java.util.UUID.randomUUID().toString();
        }
        log.info("POST /nlp/extract: clientId={}, conversationId={}, vendorId={}, requestId={}",
                MaskingUtil.maskClientId(request.getClientId()),
                request.getConversationId(),
                request.getVendorId(),
                requestId);

        try {
            NlpExtractionData result = nlpExtractionService.extractIntent(request);

            log.info("NLP_RESULT: intent={}, lang={}, segment={}, articleId={}, confidence={}, needsClarification={}",
                    result.getIntent(), result.getDetectedLanguage(), result.getClientSegment(),
                    result.getArticleId(), result.getConfidence(), result.isNeedsClarification());

            return ResponseEntity.ok(ApiResponse.success(result, requestId));

        } catch (ConversationNotFoundException ex) {
            log.warn("NLP_CONVERSATION_NOT_FOUND: conversationId={}, requestId={}",
                    request.getConversationId(), requestId);

            ApiError apiError = new ApiError(
                    "CONVERSATION_NOT_FOUND",
                    ex.getMessage(),
                    "Conversation introuvable"
            );
            return ResponseEntity.status(404).body(ApiResponse.error(apiError, requestId));
        }
    }
}
