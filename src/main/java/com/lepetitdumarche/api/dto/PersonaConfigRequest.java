package com.lepetitdumarche.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * PersonaConfigRequest — Configuration du persona vendeur (LLM tone).
 *
 * Le toneBaseline est VERROUILLÉ après première création (immutable).
 * Seuls les warmth levels et tactics restent modifiables.
 */
public record PersonaConfigRequest(

    @NotBlank(message = "vendorId est obligatoire")
    @JsonProperty("vendorId")
    String vendorId,

    @NotBlank(message = "toneBaseline est obligatoire")
    @Size(max = 20)
    @JsonProperty("toneBaseline")
    String toneBaseline,

    @Min(value = 1, message = "warmthLevelStreetMarket doit être entre 1 et 5")
    @Max(value = 5, message = "warmthLevelStreetMarket doit être entre 1 et 5")
    @JsonProperty("warmthLevelStreetMarket")
    Integer warmthLevelStreetMarket,

    @Min(value = 1, message = "warmthLevelB2b doit être entre 1 et 5")
    @Max(value = 5, message = "warmthLevelB2b doit être entre 1 et 5")
    @JsonProperty("warmthLevelB2b")
    Integer warmthLevelB2b,

    @Min(value = 1, message = "warmthLevelYouth doit être entre 1 et 5")
    @Max(value = 5, message = "warmthLevelYouth doit être entre 1 et 5")
    @JsonProperty("warmthLevelYouth")
    Integer warmthLevelYouth,

    @JsonProperty("negotiationTactics")
    List<String> negotiationTactics
) {}
