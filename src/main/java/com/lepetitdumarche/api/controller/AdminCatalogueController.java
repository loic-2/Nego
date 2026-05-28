package com.lepetitdumarche.api.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.dto.*;
import com.lepetitdumarche.domain.VendorPersona;
import com.lepetitdumarche.service.CatalogueImportService;
import com.lepetitdumarche.service.ToneBaselineLockedException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

/**
 * AdminCatalogueController — Endpoints d'administration du catalogue vendeur (Story 3.1).
 *
 * POST /api/v1/admin/catalogue/import — Import en masse (upsert) du catalogue vendeur
 * POST /api/v1/admin/persona          — Configuration du persona LLM vendeur
 * GET  /api/v1/admin/persona/{vendorId} — Lecture du persona vendeur
 *
 * ARCH-1 Backend Authority : Ces endpoints importent les données dans vendor_catalogue,
 * qui est la source de vérité pour PricingService.
 *
 * Sécurité : Protégé par JWT via SecurityConfig (Story 1.4).
 *           Les endpoints /api/v1/admin/** sont déjà couverts par anyRequest().authenticated().
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminCatalogueController {

    private final CatalogueImportService catalogueImportService;
    private final ObjectMapper objectMapper;

    /**
     * Import en masse du catalogue vendeur (upsert).
     *
     * Request body : CatalogueImportRequest { items: [...] }
     * Response 200  : CatalogueImportResponse avec décompte + erreurs
     * Response 400  : Erreur de validation (items vides, vendor inconnu)
     */
    @PostMapping("/catalogue/import")
    public ResponseEntity<ApiResponse<CatalogueImportResponse>> importCatalogue(
            @NotBlank @RequestHeader("X-Vendor-Id") String vendorId,
            @Valid @RequestBody CatalogueImportRequest request) {

        String requestId = MDC.get("requestId");

        log.info("Catalogue import request: vendorId={}, itemCount={}, requestId={}",
                vendorId, request.items().size(), requestId);

        try {
            CatalogueImportResponse result = catalogueImportService.importCatalogue(vendorId, request);

            log.info("Catalogue import complete: vendorId={}, imported={}, skipped={}, errors={}, requestId={}",
                    vendorId, result.itemsImported(), result.itemsSkipped(),
                    result.errors() != null ? result.errors().size() : 0, requestId);

            return ResponseEntity.ok(ApiResponse.success(result, requestId));

        } catch (IllegalArgumentException e) {
            log.warn("Catalogue import validation error: vendorId={}, error={}, requestId={}",
                    vendorId, e.getMessage(), requestId);
            ApiError error = new ApiError(
                    "VALIDATION_ERROR",
                    e.getMessage(),
                    "Erreur de validation : " + e.getMessage());
            return ResponseEntity.badRequest().body(ApiResponse.error(error, requestId));
        }
    }

    /**
     * Configuration du persona LLM vendeur (upsert).
     * Le toneBaseline est verrouillé après première création.
     *
     * Response 200 : Persona créé ou mis à jour
     * Response 409 : Tentative de modification du toneBaseline verrouillé
     * Response 400 : Erreur de validation
     */
    @PostMapping("/persona")
    public ResponseEntity<ApiResponse<PersonaResponse>> configurePersona(
            @Valid @RequestBody PersonaConfigRequest request) {

        String requestId = MDC.get("requestId");

        log.info("Persona config request: vendorId={}, toneBaseline={}, requestId={}",
                request.vendorId(), request.toneBaseline(), requestId);

        try {
            VendorPersona persona = catalogueImportService.configurePersona(request);

            PersonaResponse response = new PersonaResponse(
                    persona.getVendor().getId(),
                    persona.getToneBaseline(),
                    persona.getWarmthLevelStreetMarket(),
                    persona.getWarmthLevelB2b(),
                    persona.getWarmthLevelYouth(),
                    parseTactics(persona.getNegotiationTactics()),
                    persona.getUpdatedAt().toString()
            );

            log.info("Persona configured: vendorId={}, toneBaseline={}, requestId={}",
                    request.vendorId(), persona.getToneBaseline(), requestId);

            return ResponseEntity.ok(ApiResponse.success(response, requestId));

        } catch (ToneBaselineLockedException e) {
            log.warn("Persona toneBaseline locked: vendorId={}, attempted={}, requestId={}",
                    request.vendorId(), request.toneBaseline(), requestId);
            ApiError error = new ApiError(
                    "PERSONA_TONE_LOCKED",
                    e.getMessage(),
                    "Le tone baseline du persona est verrouillé après la configuration initiale");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(error, requestId));

        } catch (IllegalArgumentException e) {
            log.warn("Persona config validation error: vendorId={}, error={}, requestId={}",
                    request.vendorId(), e.getMessage(), requestId);
            ApiError error = new ApiError(
                    "VALIDATION_ERROR",
                    e.getMessage(),
                    "Erreur de validation : " + e.getMessage());
            return ResponseEntity.badRequest().body(ApiResponse.error(error, requestId));
        }
    }

    /**
     * Lecture du persona vendeur.
     *
     * Response 200 : PersonaResponse
     * Response 404 : Persona non trouvé
     */
    @GetMapping("/persona/{vendorId}")
    public ResponseEntity<ApiResponse<PersonaResponse>> getPersona(
            @PathVariable String vendorId) {

        String requestId = MDC.get("requestId");

        log.debug("Get persona request: vendorId={}, requestId={}", vendorId, requestId);

        Optional<VendorPersona> personaOpt = catalogueImportService.getPersona(vendorId);

        if (personaOpt.isEmpty()) {
            ApiError error = new ApiError(
                    "PERSONA_NOT_FOUND",
                    "No persona configured for vendor: " + vendorId,
                    "Aucun persona configuré pour ce vendeur");
            return ResponseEntity.status(404).body(ApiResponse.error(error, requestId));
        }

        VendorPersona persona = personaOpt.get();
        PersonaResponse response = new PersonaResponse(
                persona.getVendor().getId(),
                persona.getToneBaseline(),
                persona.getWarmthLevelStreetMarket(),
                persona.getWarmthLevelB2b(),
                persona.getWarmthLevelYouth(),
                parseTactics(persona.getNegotiationTactics()),
                persona.getUpdatedAt().toString()
        );

        return ResponseEntity.ok(ApiResponse.success(response, requestId));
    }

    /**
     * Parse les tactics JSON stockées en base vers une List<String>.
     */
    private List<String> parseTactics(String tacticsJson) {
        if (tacticsJson == null || tacticsJson.isBlank()) return List.of();
        try {
            return objectMapper.readValue(tacticsJson, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            log.warn("Failed to parse tactics JSON: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * PersonaResponse — DTO inline pour la réponse persona.
     */
    public record PersonaResponse(
        @com.fasterxml.jackson.annotation.JsonProperty("vendorId") String vendorId,
        @com.fasterxml.jackson.annotation.JsonProperty("toneBaseline") String toneBaseline,
        @com.fasterxml.jackson.annotation.JsonProperty("warmthLevelStreetMarket") Integer warmthLevelStreetMarket,
        @com.fasterxml.jackson.annotation.JsonProperty("warmthLevelB2b") Integer warmthLevelB2b,
        @com.fasterxml.jackson.annotation.JsonProperty("warmthLevelYouth") Integer warmthLevelYouth,
        @com.fasterxml.jackson.annotation.JsonProperty("negotiationTactics") List<String> negotiationTactics,
        @com.fasterxml.jackson.annotation.JsonProperty("updatedAt") String updatedAt
    ) {}
}
