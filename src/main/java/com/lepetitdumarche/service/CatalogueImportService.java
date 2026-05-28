package com.lepetitdumarche.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.dto.CatalogueImportRequest;
import com.lepetitdumarche.api.dto.CatalogueImportResponse;
import com.lepetitdumarche.api.dto.CatalogueItemImportRequest;
import com.lepetitdumarche.api.dto.PersonaConfigRequest;
import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.domain.VendorPersona;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import com.lepetitdumarche.repository.VendorPersonaRepository;
import com.lepetitdumarche.repository.VendorRepository;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * CatalogueImportService — Import en masse du catalogue vendeur (FR-14, Story 3.1).
 *
 * Upsert logic : si vendor_id + article_id existe → UPDATE ; sinon INSERT.
 * Atomicité partielle : les items valides sont importés même si certains échouent.
 *
 * ARCH-1 Backend Authority : ce service importe les données dans vendor_catalogue,
 * qui est la source de vérité des prix pour PricingService.
 *
 * ARCH-10 / H18 : Après import, invalide le cache Redis du vendeur
 * pour forcer le rechargement au prochain calcul de prix.
 *
 * NFR-14 CRITICAL : JAMAIS de basePrice ou costPrice dans les logs.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Validated
public class CatalogueImportService {

    private static final Set<String> VALID_TONE_BASELINES =
            Set.of("professional", "friendly", "aggressive");

    private final VendorRepository vendorRepository;
    private final VendorCatalogueRepository vendorCatalogueRepository;
    private final VendorPersonaRepository vendorPersonaRepository;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * Import en masse du catalogue vendeur avec upsert.
     *
     * @param vendorId  ID du vendeur (validé E.164 en amont)
     * @param request   Liste d'articles à importer
     * @return Résultat d'import (itemsImported, itemsSkipped, errors)
     */
    @Transactional
    public CatalogueImportResponse importCatalogue(String vendorId, @Valid CatalogueImportRequest request) {
        Vendor vendor = vendorRepository.findById(vendorId)
                .orElseThrow(() -> new IllegalArgumentException("Vendor not found: " + vendorId));

        List<CatalogueImportResponse.ImportError> errors = new ArrayList<>();
        int imported = 0;
        int skipped = 0;

        for (CatalogueItemImportRequest item : request.items()) {
            try {
                // Validation métier
                List<String> validationErrors = validateItem(item);
                if (!validationErrors.isEmpty()) {
                    for (String err : validationErrors) {
                        errors.add(new CatalogueImportResponse.ImportError(
                                item.articleId(), item.articleName(), "validation", err));
                    }
                    continue;
                }

                // Native upsert : atomique, pas de race condition (Code Review Story 3.1)
                VendorCatalogue catalogue = new VendorCatalogue();
                catalogue.setVendor(vendor);
                catalogue.setArticleId(item.articleId());
                catalogue.setArticleName(item.articleName());
                catalogue.setBasePrice(item.basePrice());
                catalogue.setCostPrice(item.costPrice());
                catalogue.setMarginMin(item.marginMin());
                catalogue.setMarginMax(item.marginMax());
                catalogue.setStockQuantity(item.stockQuantity());
                catalogue.setVolumeBreakpoints(item.volumeBreakpoints());
                catalogue.setAllowOversell(item.allowOversell() != null ? item.allowOversell() : false);
                catalogue.setMaxOversellQty(item.maxOversellQty() != null ? item.maxOversellQty() : 0);
                catalogue.setActive(true);
                catalogue.setUpdatedAt(LocalDateTime.now());
                vendorCatalogueRepository.upsertNative(catalogue);

                log.info("Catalogue item upserted: articleId={}, articleName={}, requestId={}",
                        item.articleId(), item.articleName(), MDC.get("requestId"));
                imported++;

            } catch (Exception e) {
                log.error("Unexpected error importing item: articleId={}, articleName={}, error={}, requestId={}",
                        item.articleId(), item.articleName(), e.getClass().getSimpleName(), MDC.get("requestId"));
                errors.add(new CatalogueImportResponse.ImportError(
                        item.articleId(), item.articleName(), "internal", e.getMessage()));
            }
        }

        // H18 : Invalider le cache Redis du vendeur après import (Code Review : native upsert atomique)
        if (imported > 0) {
            invalidateVendorCatalogueCache(vendorId);
        }

        return new CatalogueImportResponse(imported, skipped, errors);
    }

    /**
     * Configure ou met à jour le persona vendeur (upsert).
     * Le toneBaseline est VERROUILLÉ après première création (immutable).
     *
     * @param request Configuration persona
     * @return Persona créé ou mis à jour
     * @throws IllegalArgumentException si validation échoue
     * @throws IllegalStateException si tentative de modification du toneBaseline verrouillé (→ 409 CONFLICT)
     */
    @Transactional
    public VendorPersona configurePersona(@Valid PersonaConfigRequest request) {
        Vendor vendor = vendorRepository.findById(request.vendorId())
                .orElseThrow(() -> new IllegalArgumentException("Vendor not found: " + request.vendorId()));

        // Validation toneBaseline
        if (!VALID_TONE_BASELINES.contains(request.toneBaseline())) {
            throw new IllegalArgumentException(
                    "toneBaseline invalide : '" + request.toneBaseline()
                    + "'. Valeurs acceptées : " + VALID_TONE_BASELINES);
        }

        // Validation warmth levels (1-5)
        validateWarmthLevels(request);

        Optional<VendorPersona> existing = vendorPersonaRepository.findByVendorId(request.vendorId());

        VendorPersona persona;
        if (existing.isPresent()) {
            persona = existing.get();

            // LOCK : toneBaseline immutable après première création
            if (!persona.getToneBaseline().equals(request.toneBaseline())) {
                throw new ToneBaselineLockedException(
                        "Persona tone baseline is locked after initial configuration");
            }

            // Mise à jour des champs modifiables
            persona.setWarmthLevelStreetMarket(request.warmthLevelStreetMarket());
            persona.setWarmthLevelB2b(request.warmthLevelB2b());
            persona.setWarmthLevelYouth(request.warmthLevelYouth());
            if (request.negotiationTactics() != null) {
                persona.setNegotiationTactics(serializeTactics(request.negotiationTactics()));
            }
            persona.setUpdatedAt(LocalDateTime.now());
            vendorPersonaRepository.save(persona);

            log.info("Persona updated: vendorId={}, toneBaseline={} (locked), requestId={}",
                    request.vendorId(), persona.getToneBaseline(), MDC.get("requestId"));

        } else {
            // Création initiale
            persona = new VendorPersona();
            persona.setVendor(vendor);
            persona.setToneBaseline(request.toneBaseline());
            persona.setWarmthLevelStreetMarket(request.warmthLevelStreetMarket());
            persona.setWarmthLevelB2b(request.warmthLevelB2b());
            persona.setWarmthLevelYouth(request.warmthLevelYouth());
            if (request.negotiationTactics() != null) {
                persona.setNegotiationTactics(serializeTactics(request.negotiationTactics()));
            }
            persona.setUpdatedAt(LocalDateTime.now());
            vendorPersonaRepository.save(persona);

            log.info("Persona created: vendorId={}, toneBaseline={}, requestId={}",
                    request.vendorId(), request.toneBaseline(), MDC.get("requestId"));
        }

        // H18 : invalider le cache persona Redis
        invalidatePersonaCache(request.vendorId());

        return persona;
    }

    /**
     * Récupère le persona d'un vendeur.
     */
    @Transactional(readOnly = true)
    public Optional<VendorPersona> getPersona(String vendorId) {
        return vendorPersonaRepository.findByVendorId(vendorId);
    }

    // ──────────────────────── VALIDATION ────────────────────────

    /**
     * Valide un article avant import.
     * Retourne la liste des erreurs (vide = valide).
     */
    private List<String> validateItem(CatalogueItemImportRequest item) {
        List<String> errors = new ArrayList<>();

        // basePrice > 0
        if (item.basePrice() == null || item.basePrice() <= 0) {
            errors.add("basePrice doit être > 0");
        }
        // costPrice > 0
        if (item.costPrice() == null || item.costPrice() <= 0) {
            errors.add("costPrice doit être > 0");
        }
        // marginMin >= 0
        if (item.marginMin() != null && item.marginMin().compareTo(BigDecimal.ZERO) < 0) {
            errors.add("marginMin doit être >= 0");
        }
        // marginMin <= marginMax
        if (item.marginMin() != null && item.marginMax() != null
                && item.marginMin().compareTo(item.marginMax()) > 0) {
            errors.add("marginMin (" + item.marginMin() + ") doit être <= marginMax (" + item.marginMax() + ")");
        }
        // basePrice >= costPrice
        if (item.basePrice() != null && item.costPrice() != null
                && item.basePrice() < item.costPrice()) {
            errors.add("basePrice doit être >= costPrice (prix de vente doit couvrir le coût)");
        }
        // Oversell cohérence
        boolean allowOversell = item.allowOversell() != null && item.allowOversell();
        int maxOversellQty = item.maxOversellQty() != null ? item.maxOversellQty() : 0;
        // allowOversell=false ne devrait pas avoir maxOversellQty > 0 (Code Review Story 3.1)
        if (!allowOversell && maxOversellQty > 0) {
            errors.add("allowOversell=false avec maxOversellQty=" + maxOversellQty + " est incohérent");
        }
        if (allowOversell && maxOversellQty <= 0) {
            errors.add("allowOversell=true nécessite maxOversellQty > 0");
        }
        // Volume breakpoints JSON validation
        if (item.volumeBreakpoints() != null && !item.volumeBreakpoints().isBlank()) {
            try {
                List<Map<String, Object>> breakpoints = objectMapper.readValue(
                        item.volumeBreakpoints(),
                        new TypeReference<List<Map<String, Object>>>() {});
                for (int i = 0; i < breakpoints.size(); i++) {
                    Map<String, Object> bp = breakpoints.get(i);
                    if (!bp.containsKey("qty") || !bp.containsKey("discount")) {
                        errors.add("volumeBreakpoints[" + i + "] : champs 'qty' et 'discount' requis");
                    }
                    Object qty = bp.get("qty");
                    if (qty instanceof Number n && n.intValue() <= 0) {
                        errors.add("volumeBreakpoints[" + i + "].qty doit être > 0");
                    }
                }
            } catch (Exception e) {
                errors.add("volumeBreakpoints JSON invalide : " + e.getMessage());
            }
        }

        return errors;
    }

    /**
     * Valide les warmth levels (1-5).
     */
    private void validateWarmthLevels(PersonaConfigRequest request) {
        int[] levels = {
            request.warmthLevelStreetMarket(),
            request.warmthLevelB2b(),
            request.warmthLevelYouth()
        };
        String[] names = {"warmthLevelStreetMarket", "warmthLevelB2b", "warmthLevelYouth"};
        for (int i = 0; i < levels.length; i++) {
            if (levels[i] < 1 || levels[i] > 5) {
                throw new IllegalArgumentException(names[i] + " doit être entre 1 et 5, reçu: " + levels[i]);
            }
        }
    }

    // ──────────────────────── CACHE INVALIDATION ────────────────────────

    /**
     * Invalide tout le cache catalogue Redis pour un vendeur (H18).
     * Après import, force le PricingService à recharger depuis PostgreSQL.
     */
    private void invalidateVendorCatalogueCache(String vendorId) {
        try {
            String pattern = "vendor:" + vendorId + ":catalogue:*";
            Set<String> keys = redisTemplate.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                Long deleted = redisTemplate.delete(keys);
                log.info("Catalogue cache invalidated: vendorId={}, keysDeleted={}, requestId={}",
                        vendorId, deleted, MDC.get("requestId"));
            } else {
                log.debug("No catalogue cache keys to invalidate: vendorId={}, requestId={}",
                        vendorId, MDC.get("requestId"));
            }
        } catch (Exception e) {
            // Redis KO — non bloquant, le cache expirera naturellement
            log.warn("Failed to invalidate catalogue cache (Redis may be down): vendorId={}, error={}, requestId={}",
                    vendorId, e.getClass().getSimpleName(), MDC.get("requestId"));
        }
    }

    /**
     * Invalide le cache persona Redis pour un vendeur (H18).
     */
    private void invalidatePersonaCache(String vendorId) {
        try {
            String key = "vendor:" + vendorId + ":persona";
            redisTemplate.delete(key);
            log.debug("Persona cache invalidated: vendorId={}, requestId={}",
                    vendorId, MDC.get("requestId"));
        } catch (Exception e) {
            log.warn("Failed to invalidate persona cache (Redis may be down): vendorId={}, error={}, requestId={}",
                    vendorId, e.getClass().getSimpleName(), MDC.get("requestId"));
        }
    }

    // ──────────────────────── UTILITAIRES ────────────────────────

    /**
     * Sérialise la liste de tactics en JSON pour stockage en base.
     */
    private String serializeTactics(List<String> tactics) {
        try {
            return objectMapper.writeValueAsString(tactics);
        } catch (Exception e) {
            log.warn("Failed to serialize negotiation tactics, storing as empty array: {}", e.getMessage());
            return "[]";
        }
    }
}
