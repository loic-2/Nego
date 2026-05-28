package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/**
 * Request DTO for POST /api/v1/llm/generate — Story 2.5.
 *
 * Appelé par n8n APRÈS /negotiate et AVANT variable wait + mute check + send.
 * ARCH-1: Le LLM reçoit les prix en input — il ne les génère JAMAIS.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmGenerateRequest {

    @NotBlank
    @Size(max = 100)
    private String clientId;

    @NotBlank
    @Size(max = 50)
    private String vendorId;

    @NotNull
    @Positive
    private Long conversationId;

    @NotNull
    @Positive
    private BigDecimal suggestedPrice;

    @NotNull
    @PositiveOrZero
    private BigDecimal maxDiscount;

    @NotNull
    @Positive
    private BigDecimal minAllowedPrice;

    private Long pricingDecisionId;

    @NotBlank
    private String articleId;

    @NotBlank
    private String articleName;

    @Positive
    private Integer quantity;

    @NotBlank
    private String intent;

    @NotBlank
    private String detectedLanguage;

    @NotBlank
    private String clientSegment;

    @Size(max = 50)
    private List<MessageEntry> messageHistory;

    /**
     * Représente un message dans l'historique de conversation.
     */
    public record MessageEntry(
            String role,
            String content,
            String timestamp
    ) {}
}
