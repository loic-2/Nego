package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Story 1.3 — AC-4 : Requête d'invalidation de cache Redis pour un article vendeur.
 */
public record CacheInvalidationRequest(
        @NotBlank @Size(max = 100) String vendorId,
        @NotBlank @Size(max = 100) String articleId
) {}
