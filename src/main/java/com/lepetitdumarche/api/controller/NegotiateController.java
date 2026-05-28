package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.ApiError;
import com.lepetitdumarche.api.dto.ApiResponse;
import com.lepetitdumarche.api.dto.NegotiateRequest;
import com.lepetitdumarche.api.dto.PricingResponse;
import com.lepetitdumarche.exception.ArticleNotFoundException;
import com.lepetitdumarche.exception.PriceCircuitBreakerException;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.service.NegotiationService;
import com.lepetitdumarche.service.NegotiationService.NegotiationOutcome;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

/**
 * NegotiateController — Endpoint principal de négociation (FR-4, FR-5, Story 1.2).
 *
 * POST /api/v1/negotiate — appelé par n8n après extraction d'intent.
 *
 * ARCH-1: Ce contrôleur délègue TOUT le pricing à PricingService.
 * Story 1.2: llmResponse = null (LLM implémenté en Story 2.5).
 * variableDelaySeconds calculé ici, appliqué par n8n Wait node (FR-7).
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/negotiate")
@RequiredArgsConstructor
public class NegotiateController {

    private final NegotiationService negotiationService;

    /**
     * Calcule le prix et persiste la négociation.
     *
     * Request: { clientId, vendorId, message, messageType, phoneNumber, language }
     * Response 200: PricingResponse avec suggestedPrice, maxDiscount, minAllowedPrice, variableDelaySeconds
     * Response 400: PRICING_CIRCUIT_BREAKER si prix < marge minimale
     * Response 404: ARTICLE_NOT_FOUND si article introuvable dans le catalogue
     */
    @PostMapping
    public ResponseEntity<ApiResponse<PricingResponse>> negotiate(
            @Valid @RequestBody NegotiateRequest request) {

        String requestId = MDC.get("requestId");

        // Story 2.3: Utiliser les champs NLP s'ils sont fournis,
        // sinon fallback sur extraction basique (Story 1.2 - rétrocompatibilité)
        String articleId = request.getArticleId() != null
                ? request.getArticleId()
                : extractArticleId(request);
        int quantity = request.getQuantity() != null
                ? request.getQuantity()
                : extractQuantity(request);

        log.info("Negotiate request: vendorId={}, clientId={}, articleId={}, qty={}, intent={}, lang={}, segment={}, requestId={}",
                request.getVendorId(), request.getClientId(), articleId, quantity,
                request.getIntent(), request.getDetectedLanguage(), request.getClientSegment(),
                requestId);

        try {
            NegotiationOutcome outcome = negotiationService.processNegotiation(
                    request.getClientId(),
                    request.getVendorId(),
                    request.getPhoneNumber(),
                    request.getMessage(),
                    request.getMessageType(),
                    request.getLanguage(),
                    articleId,
                    quantity
            );

            PricingResponse response = buildPricingResponse(outcome);
            return ResponseEntity.ok(ApiResponse.success(response, requestId));

        } catch (PriceCircuitBreakerException ex) {
            log.warn("Circuit breaker: vendorId={}, articleId={}, requestId={}",
                    ex.getVendorId(), ex.getArticleId(), requestId);
            // Audit log du rejet (sans prix — NFR-14)
            // F-6: protégé — si DB KO l'audit échoue silencieusement mais HTTP 400 est conservé
            try {
                negotiationService.persistRejectionAudit(
                        ex.getVendorId(), request.getClientId(), ex.getArticleId(), requestId);
            } catch (Exception auditEx) {
                log.warn("Rejection audit failed (non-critical): {}, requestId={}",
                        auditEx.getMessage(), requestId);
            }

            ApiError apiError = new ApiError(
                    "PRICING_CIRCUIT_BREAKER",
                    "Price violates vendor margin protection",
                    "Désolé, ce prix n'est pas possible"
            );
            return ResponseEntity.badRequest().body(ApiResponse.error(apiError, requestId));

        } catch (ArticleNotFoundException ex) {
            log.warn("Article not found: vendorId={}, articleId={}, requestId={}",
                    ex.getVendorId(), ex.getArticleId(), requestId);

            ApiError apiError = new ApiError(
                    "ARTICLE_NOT_FOUND",
                    "No catalogue entry for '" + ex.getArticleId() + "' from this vendor",
                    "Désolé, article introuvable"
            );
            return ResponseEntity.status(404).body(ApiResponse.error(apiError, requestId));

        } catch (VendorNotFoundException ex) {
            log.warn("Vendor not found: vendorId={}, requestId={}", ex.getVendorId(), requestId);

            ApiError apiError = new ApiError(
                    "VENDOR_NOT_FOUND",
                    "Vendor not found: " + ex.getVendorId(),
                    "Désolé, vendeur introuvable"
            );
            return ResponseEntity.status(404).body(ApiResponse.error(apiError, requestId));
        }
    }

    /**
     * Construit le PricingResponse depuis le NegotiationOutcome.
     * Story 1.2: llmResponse = null, warmthLevel = null, confidenceScore = null.
     * Ces champs seront renseignés par Story 2.5 (LLM integration).
     */
    private PricingResponse buildPricingResponse(NegotiationOutcome outcome) {
        var negotiation = outcome.negotiation();
        var pricing = outcome.pricingResult();

        PricingResponse response = new PricingResponse();
        response.setNegotiationId("neg_" + negotiation.getId());
        response.setArticleDetected(negotiation.getArticleId());
        response.setQuantityRequested(negotiation.getQuantityRequested());
        // NFR-14: ces valeurs sont renvoyées au client — c'est voulu (pas des logs)
        response.setSuggestedPrice(BigDecimal.valueOf(pricing.suggestedPrice()));
        response.setMaxDiscount(BigDecimal.valueOf(pricing.maxDiscount()));
        response.setMinAllowedPrice(BigDecimal.valueOf(pricing.minAllowedPrice()));
        response.setLlmResponse(null);       // Story 2.5
        response.setWarmthLevel(null);       // Story 2.5
        response.setConfidenceScore(null);   // Story 2.5
        response.setVariableDelaySeconds(negotiation.getVariableDelaySeconds());
        response.setEstimatedTotalDelay(negotiation.getVariableDelaySeconds() + "s variable delay — n8n Wait node");
        return response;
    }

    /**
     * Extraction basique de l'articleId depuis la requête.
     *
     * Story 1.2: Le message contient l'articleId directement (pour tests d'intégration).
     * Story 2.3: Remplacé par IntentDetectionService (NLP complet).
     *
     * Heuristique MVP: utilise le message brut comme articleId si aucun champ dédié.
     * Le caller (n8n) devrait passer articleId dans un champ séparé à terme.
     */
    private String extractArticleId(NegotiateRequest request) {
        // Pour Story 1.2: le message est traité comme articleId
        // À remplacer par la detection NLP en Story 2.3
        if (request.getMessage() != null && !request.getMessage().isBlank()) {
            String normalized = request.getMessage().trim().toLowerCase().replaceAll("\\s+", "_");
            // F-3: cap à 100 chars — contrainte DB article_id length=100
            return normalized.length() > 100 ? normalized.substring(0, 100) : normalized;
        }
        return null;
    }

    private int extractQuantity(NegotiateRequest request) {
        // Quantité par défaut = 1 pour Story 1.2
        // Story 2.3 (NLP) extraira la quantité réelle du message
        return 1;
    }
}
