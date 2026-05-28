package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.ApiError;
import com.lepetitdumarche.api.dto.ApiResponse;
import com.lepetitdumarche.api.dto.CacheInvalidationRequest;
import com.lepetitdumarche.api.dto.CacheInvalidationResult;
import com.lepetitdumarche.service.PricingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Story 1.3 — AC-4 : Endpoint admin d'invalidation du cache Redis.
 *
 * POST /api/v1/admin/cache/invalidate — invalide le cache catalogue pour un article vendeur.
 * Appelé lors d'une mise à jour du catalogue par le vendeur.
 *
 * ARCH-1 Backend Authority : cet endpoint ne fait que de la gestion de cache.
 * Il ne modifie pas les données de prix.
 *
 * Note MVP : Pas d'authentification OTP (Story 1.4 sécurisera les endpoints admin).
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/admin/cache")
@RequiredArgsConstructor
public class AdminCacheController {

    private final PricingService pricingService;

    /**
     * Invalide le cache Redis pour un article du catalogue vendeur.
     *
     * @param request vendorId + articleId (validés @NotBlank)
     * @return 200 avec CacheInvalidationResult si OK, 500 si Redis KO
     */
    @PostMapping("/invalidate")
    public ResponseEntity<ApiResponse<CacheInvalidationResult>> invalidate(
            @Valid @RequestBody CacheInvalidationRequest request) {

        String requestId = MDC.get("requestId");

        log.info("Cache invalidation request: vendorId={}, articleId={}, requestId={}",
                request.vendorId(), request.articleId(), requestId);

        try {
            boolean deleted = pricingService.invalidateCatalogue(
                    request.vendorId(), request.articleId());

            CacheInvalidationResult result = new CacheInvalidationResult(
                    request.vendorId(), request.articleId(), deleted, java.time.Instant.now().toString());

            return ResponseEntity.ok(ApiResponse.success(result, requestId));

        } catch (org.springframework.dao.DataAccessException e) {
            // Redis KO — panne infrastructure
            // NFR-14 : aucune valeur de prix dans le message d'erreur
            log.warn("Cache invalidation failed (Redis KO): vendorId={}, articleId={}, error={}, requestId={}",
                    request.vendorId(), request.articleId(),
                    e.getClass().getSimpleName(), requestId);

            ApiError error = new ApiError(
                    "CACHE_INVALIDATION_FAILED",
                    "Cache invalidation temporarily unavailable. The catalogue update is still effective.",
                    null);
            return ResponseEntity.internalServerError()
                    .body(ApiResponse.error(error, requestId));

        } catch (Exception e) {
            // Bogue ou erreur inattendue (NPE, etc.)
            log.error("Unexpected error during cache invalidation: vendorId={}, articleId={}, requestId={}",
                    request.vendorId(), request.articleId(), requestId, e);

            ApiError error = new ApiError(
                    "INTERNAL_ERROR",
                    "An unexpected error occurred.",
                    null);
            return ResponseEntity.internalServerError()
                    .body(ApiResponse.error(error, requestId));
        }
    }
}
