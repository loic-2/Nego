package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

/**
 * NegotiateRequest — payload POST /api/v1/negotiate.
 *
 * F-5 (code review Story 1.2): Bean Validation ajoutée — @Valid dans NegotiateController
 * est maintenant actionnable. Un payload {} vide retourne HTTP 400 avec erreurs de validation.
 *
 * Story 2.3: Champs NLP ajoutés (articleId, quantity, detectedLanguage, clientSegment,
 * intent, conversationId). Optionnels pour rétrocompatibilité avec les callers sans NLP.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NegotiateRequest {

    @NotBlank(message = "clientId is required")
    @Size(max = 50, message = "clientId must not exceed 50 characters")
    private String clientId;

    @NotBlank(message = "vendorId is required")
    @Size(max = 50, message = "vendorId must not exceed 50 characters")
    private String vendorId;

    @NotBlank(message = "message is required")
    private String message;

    @Size(max = 10, message = "messageType must not exceed 10 characters")
    private String messageType;

    @NotBlank(message = "phoneNumber is required")
    @Size(max = 20, message = "phoneNumber must not exceed 20 characters")
    private String phoneNumber;

    @Size(max = 20, message = "language must not exceed 20 characters")
    private String language;

    // ── Story 2.3: NLP enrichment fields (optional for backward compatibility) ──

    /** Article ID from NLP extraction (Story 2.3). Overrides basic extraction. */
    @Size(max = 100, message = "articleId must not exceed 100 characters")
    private String articleId;

    /** Quantity from NLP extraction (Story 2.3). Overrides default quantity=1. */
    @Positive(message = "quantity must be positive")
    private Integer quantity;

    /** Detected language from NLP (Story 2.3): fr, cm, en */
    @Size(max = 5, message = "detectedLanguage must not exceed 5 characters")
    private String detectedLanguage;

    /** Client segment from NLP (Story 2.3): street, b2b, youth */
    @Size(max = 20, message = "clientSegment must not exceed 20 characters")
    private String clientSegment;

    /** Intent from NLP (Story 2.3): inquiry, negotiation, confirmation, confusion, cancellation */
    @Size(max = 20, message = "intent must not exceed 20 characters")
    private String intent;

    /** Conversation ID from Story 2.2 for history context (FR-9) */
    private Long conversationId;
}
