package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * NlpExtractionRequest — DTO pour POST /api/v1/nlp/extract.
 *
 * Appelé par n8n après réception du message (Story 2.2) et avant
 * le pricing (Story 1.2). Extrait article, quantité, intention,
 * langue et segment client du texte brut.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NlpExtractionRequest {

    @NotBlank(message = "message est requis")
    @Size(max = 2000, message = "message ne doit pas dépasser 2000 caractères")
    private String message;

    @NotBlank(message = "clientId est requis")
    @Size(max = 100, message = "clientId ne doit pas dépasser 100 caractères")
    private String clientId;

    @NotBlank(message = "vendorId est requis")
    @Size(max = 50, message = "vendorId ne doit pas dépasser 50 caractères")
    private String vendorId;

    @NotNull(message = "conversationId est requis")
    @Positive(message = "conversationId doit être positif")
    private Long conversationId;

    @Size(max = 5, message = "detectedLanguageHint ne doit pas dépasser 5 caractères")
    @jakarta.validation.constraints.Pattern(regexp = "^(fr|cm|en)?$",
            message = "detectedLanguageHint doit être 'fr', 'cm', 'en' ou vide")
    private String detectedLanguageHint;
}
