package com.lepetitdumarche.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.controller.AdminCacheController;
import com.lepetitdumarche.api.dto.CacheInvalidationRequest;
import com.lepetitdumarche.service.PricingService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Story 1.3 — AC-4 (T4.5) : Test de l'endpoint d'invalidation de cache admin.
 *
 * Trois cas :
 * 1. Succès HTTP 200 — invalidation OK
 * 2. Redis KO HTTP 500 — message safe sans prix (NFR-14)
 * 3. Erreur inattendue HTTP 500 — code INTERNAL_ERROR
 */
@WebMvcTest(AdminCacheController.class)
@Import(TestSecurityConfig.class)
@DisplayName("AdminCacheController - Invalidation de cache (Story 1.3 AC-4)")
class CacheInvalidationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private PricingService pricingService;

    @Test
    @DisplayName("Succès : invalidation OK → HTTP 200 avec CacheInvalidationResult")
    void givenValidRequest_whenInvalidateCache_thenReturns200() throws Exception {
        // GIVEN : requête valide + mock du retour de invalidateCatalogue
        CacheInvalidationRequest request = new CacheInvalidationRequest("vendor-123", "article-456");
        when(pricingService.invalidateCatalogue("vendor-123", "article-456")).thenReturn(true);

        // WHEN / THEN
        mockMvc.perform(post("/api/v1/admin/cache/invalidate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.vendorId").value("vendor-123"))
                .andExpect(jsonPath("$.data.articleId").value("article-456"))
                .andExpect(jsonPath("$.data.deleted").value(true))
                .andExpect(jsonPath("$.data.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.error").doesNotExist());

        // Vérifier que le service a bien été appelé
        verify(pricingService).invalidateCatalogue("vendor-123", "article-456");
    }

    @Test
    @DisplayName("Redis KO : DataAccessException → HTTP 500 CACHE_INVALIDATION_FAILED")
    void givenRedisFailure_whenInvalidateCache_thenReturns500WithSafeMessage() throws Exception {
        // GIVEN : Redis KO (DataAccessException)
        when(pricingService.invalidateCatalogue(anyString(), anyString()))
                .thenThrow(new org.springframework.dao.DataAccessException("Redis connection timeout") {});

        CacheInvalidationRequest request = new CacheInvalidationRequest("vendor-123", "article-456");

        // WHEN / THEN
        mockMvc.perform(post("/api/v1/admin/cache/invalidate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("CACHE_INVALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.message").isNotEmpty())
                // NFR-14 : pas de TTL exposé dans le message d'erreur
                .andExpect(jsonPath("$.error.message").value(containsString("temporarily unavailable")));
    }

    @Test
    @DisplayName("Erreur inattendue : Exception → HTTP 500 INTERNAL_ERROR")
    void givenUnexpectedException_whenInvalidateCache_thenReturns500InternalError() throws Exception {
        // GIVEN : erreur inattendue (NPE, etc. — pas une DataAccessException)
        when(pricingService.invalidateCatalogue(anyString(), anyString()))
                .thenThrow(new NullPointerException("Unexpected null"));

        CacheInvalidationRequest request = new CacheInvalidationRequest("vendor-123", "article-456");

        // WHEN / THEN
        mockMvc.perform(post("/api/v1/admin/cache/invalidate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));
    }

    @Test
    @DisplayName("Validation : requête sans vendorId → HTTP 400")
    void givenMissingVendorId_whenInvalidateCache_thenReturns400() throws Exception {
        // GIVEN : vendorId manquant (le body serait invalide sans le @NotBlank)
        String invalidBody = "{\"articleId\":\"article-456\"}";

        mockMvc.perform(post("/api/v1/admin/cache/invalidate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest());
    }
}
