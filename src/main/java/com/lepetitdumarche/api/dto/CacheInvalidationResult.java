package com.lepetitdumarche.api.dto;

/**
 * Story 1.3 — AC-4 : Résultat d'invalidation de cache Redis.
 *
 * Note : Le constructeur avec tous les arguments est utilisé directement par le controller.
 * Le champ {@code deleted} reflète la valeur réelle retournée par RedisTemplate.delete().
 */
public record CacheInvalidationResult(
        String vendorId,
        String articleId,
        boolean deleted,
        String timestamp
) {}
