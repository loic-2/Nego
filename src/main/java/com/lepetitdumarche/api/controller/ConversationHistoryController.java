package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.ApiResponse;
import com.lepetitdumarche.api.dto.ConversationHistoryResponse;
import com.lepetitdumarche.api.dto.LlmGenerateRequest;
import com.lepetitdumarche.exception.ConversationNotFoundException;
import com.lepetitdumarche.service.InteractionHistoryService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * ConversationHistoryController — Endpoint de récupération de l'historique d'interaction (Story 2.6).
 *
 * GET /api/v1/conversations/{conversationId}/history
 * Appelé par n8n entre /messages/receive et /llm/generate pour peupler messageHistory.
 * Protégé par OTP via OtpAuthenticationFilter + Rate Limiting.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/conversations")
@RequiredArgsConstructor
public class ConversationHistoryController {

    private final InteractionHistoryService historyService;

    /**
     * Récupère l'historique complet formaté pour le LLM.
     *
     * @param conversationId        ID du message de référence
     * @param maxMessages           Nombre max de messages (1-100, défaut 50)
     * @param includeVendorMessages Inclure les messages vendeur (défaut true)
     * @return Historique formaté avec métadonnées
     */
    @GetMapping("/{conversationId}/history")
    public ResponseEntity<ApiResponse<ConversationHistoryResponse>> getHistory(
            @PathVariable Long conversationId,
            @RequestParam(defaultValue = "50") int maxMessages,
            @RequestParam(defaultValue = "true") boolean includeVendorMessages,
            HttpServletRequest request) {

        String requestId = (String) request.getAttribute("requestId");
        log.info("GET_HISTORY: conversationId={}, maxMessages={}, includeVendor={}",
                conversationId, maxMessages, includeVendorMessages);

        // Validate path param
        if (conversationId == null || conversationId <= 0) {
            return ResponseEntity.badRequest()
                    .body(ApiResponse.error(new com.lepetitdumarche.api.dto.ApiError(
                            "INVALID_CONVERSATION_ID",
                            "conversationId must be positive",
                            null), requestId));
        }

        // P7: Single transactional call instead of 4 separate DB hits
        InteractionHistoryService.HistoryResult result = historyService.getHistoryWithMeta(
                conversationId, maxMessages, includeVendorMessages);

        ConversationHistoryResponse response = ConversationHistoryResponse.builder()
                .conversationId(conversationId)
                .clientId(result.clientId())
                .vendorId(result.vendorId())
                .totalMessages(result.totalMessages())
                .messageHistory(result.history())
                .build();

        return ResponseEntity.ok(ApiResponse.success(response, requestId));
    }

    /**
     * Gère le cas ConversationNotFoundException → HTTP 404.
     */
    @ExceptionHandler(ConversationNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(
            ConversationNotFoundException ex, HttpServletRequest request) {
        String requestId = (String) request.getAttribute("requestId");
        return ResponseEntity.status(404)
                .body(ApiResponse.error(new com.lepetitdumarche.api.dto.ApiError(
                        "CONVERSATION_NOT_FOUND",
                        "Conversation with ID " + ex.getConversationId() + " not found",
                        null), requestId));
    }
}
