package com.lepetitdumarche.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * CatalogueItemImportRequest — Un article à importer dans le catalogue vendeur.
 *
 * NFR-14 CRITICAL: Les champs basePrice et costPrice ne doivent JAMAIS
 * apparaître en clair dans les logs. Utiliser MaskingUtil ou omettre.
 */
public record CatalogueItemImportRequest(

    @NotBlank(message = "articleId est obligatoire")
    @Size(max = 100, message = "articleId max 100 caractères")
    @JsonProperty("articleId")
    String articleId,

    @NotBlank(message = "articleName est obligatoire")
    @Size(max = 100, message = "articleName max 100 caractères")
    @JsonProperty("articleName")
    String articleName,

    @jakarta.validation.constraints.NotNull(message = "basePrice est obligatoire")
    @Positive(message = "basePrice doit être > 0")
    @JsonProperty("basePrice")
    Integer basePrice,

    @jakarta.validation.constraints.NotNull(message = "costPrice est obligatoire")
    @Positive(message = "costPrice doit être > 0")
    @JsonProperty("costPrice")
    Integer costPrice,

    @Min(value = 0, message = "marginMin doit être >= 0")
    @JsonProperty("marginMin")
    java.math.BigDecimal marginMin,

    @Min(value = 0, message = "marginMax doit être >= 0")
    @JsonProperty("marginMax")
    java.math.BigDecimal marginMax,

    @Min(value = 0, message = "stockQuantity doit être >= 0")
    @JsonProperty("stockQuantity")
    Integer stockQuantity,

    @JsonProperty("volumeBreakpoints")
    String volumeBreakpoints,

    @JsonProperty("allowOversell")
    Boolean allowOversell,

    @Min(value = 0, message = "maxOversellQty doit être >= 0")
    @JsonProperty("maxOversellQty")
    Integer maxOversellQty
) {}
