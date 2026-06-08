package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.ApiError;
import com.lepetitdumarche.api.dto.ApiResponse;
import com.lepetitdumarche.api.dto.MessageReceptionRequest;
import com.lepetitdumarche.api.dto.MessageReceptionResponse;
import com.lepetitdumarche.api.dto.SecretCommandRequest;
import com.lepetitdumarche.api.dto.SecretCommandResponse;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.exception.WebhookProcessingException;
import com.lepetitdumarche.service.MessageReceptionService;
import com.lepetitdumarche.service.MessageReceptionService.MessageReceptionResult;
import com.lepetitdumarche.service.MessageReceptionService.SecretCommandResult;
import com.lepetitdumarche.util.MaskingUtil;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * MessageReceptionController — Point d'entrée unique pour la réception
 * des messages WhatsApp (FR-1, FR-2, Story 2.2).
 *
 * POST /api/v1/messages/receive — appelé par n8n après réception webhook
 * WhatsApp et STT éventuel. Persiste le message brut dans conversations.
 *
 * Sécurité : protégé par OTP comme tous les endpoints /api/v1/* (Story 1.4).
 * Rate limiting : déjà actif via RateLimitingFilter (100 req/min).
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/v1/messages")
@RequiredArgsConstructor
public class MessageReceptionController {

    private final MessageReceptionService messageReceptionService;

    /**
     * POST /api/v1/messages/receive
     *
     * Appelé par n8n après réception d'un message WhatsApp (texte ou voice note transcrite).
     * Le message est persité dans conversations AVANT tout traitement ultérieur.
     *
     * Request: { clientId, vendorId, phoneNumber, messageText, messageType, mediaUrl?, mediaMimeType?, timestamp? }
     * Response 200: MessageReceptionResponse avec conversationId ou blocked=true
     * Response 400: Validation error (champs requis manquants)
     * Response 404: VENDOR_NOT_FOUND
     * Response 503: WEBHOOK_PROCESSING_ERROR (DB KO → n8n retry)
     */
    @PostMapping("/receive")
    public ResponseEntity<ApiResponse<MessageReceptionResponse>> receiveMessage(
            @Valid @RequestBody MessageReceptionRequest request) {

        String requestId = MDC.get("requestId");
        log.info("POST /messages/receive: clientId={}, vendorId={}, type={}, requestId={}",
                MaskingUtil.maskClientId(request.getClientId()),
                request.getVendorId(),
                request.getMessageType(),
                requestId);

        try {
            MessageReceptionResult result = messageReceptionService.receiveMessage(request);
            MessageReceptionResponse response = result.toResponse();

            return ResponseEntity.ok(ApiResponse.success(response, requestId));

        } catch (VendorNotFoundException ex) {
            log.warn("VENDOR_NOT_FOUND: vendorId={}, requestId={}", ex.getVendorId(), requestId);

            ApiError apiError = new ApiError(
                    "VENDOR_NOT_FOUND",
                    "Vendor not found: " + ex.getVendorId(),
                    "Désolé, vendeur introuvable"
            );
            return ResponseEntity.status(404).body(ApiResponse.error(apiError, requestId));

        } catch (WebhookProcessingException ex) {
            log.error("WEBHOOK_PROCESSING_ERROR: service={}, requestId={}",
                    ex.getService(), requestId, ex);

            ApiError apiError = new ApiError(
                    "WEBHOOK_PROCESSING_ERROR",
                    "Service '" + ex.getService() + "' indisponible. Réessayez.",
                    null
            );
            return ResponseEntity.status(503).body(ApiResponse.error(apiError, requestId));
        }
    }

    /**
     * POST /api/v1/messages/secret-detect
     *
     * Détecte et traite les commandes secrètes FR-10 (Conversational Ops).
     * Appelé par n8n AVANT le routage de négociation normal.
     *
     * Commandes supportées :
     * - "continue +237XXXXXXXXX" → démutage secret
     * - "admin" / "menu" → forcer le menu admin
     *
     * Request: { vendorId, phoneNumber, messageText }
     * Response: { handled, commandType, responseMessage }
     */
    @PostMapping("/secret-detect")
    public ResponseEntity<SecretCommandResponse> detectSecretCommand(
            @Valid @RequestBody SecretCommandRequest request) {

        String requestId = MDC.get("requestId");
        log.debug("SECRET_DETECT: vendorId={}, phone={}, requestId={}",
                request.getVendorId(),
                MaskingUtil.maskClientId(request.getPhoneNumber()),
                requestId);

        SecretCommandResult result = messageReceptionService.detectAndHandleSecretCommand(
                request.getMessageText(),
                request.getVendorId(),
                request.getPhoneNumber()
        );

        SecretCommandResponse response = SecretCommandResponse.builder()
                .handled(result.handled())
                .commandType(result.commandType())
                .responseMessage(result.responseMessage())
                .build();

        return ResponseEntity.ok(response);
    }
}
