package com.lepetitdumarche.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.exception.ArticleNotFoundException;
import com.lepetitdumarche.exception.PriceCircuitBreakerException;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * PricingService — Moteur de prix déterministe (FR-4, FR-5, Story 1.2).
 *
 * ARCH-1 Backend Authority: seule source de vérité pour les prix.
 * Le LLM ne génère, ne valide, ne modifie JAMAIS un prix.
 *
 * NFR-9: Circuit-breaker absolu — 0% hallucination tolérée.
 * NFR-14: Aucune valeur de prix en clair dans les logs.
 * ARCH-10: Cache Redis avec fallback PostgreSQL (Chaos H1).
 * Chaos H5: Pricing rules snapshotées par session.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PricingService {

    private static final String CACHE_KEY_CATALOGUE = "vendor:%s:catalogue:%s";
    private static final String CACHE_KEY_SESSION_SNAPSHOT = "vendor:%s:pricing_rules:session:%s";

    private final VendorCatalogueRepository vendorCatalogueRepository;
    private final RedisTemplate<String, Object> redisTemplate;
    @Qualifier("redisObjectMapper")  // F-1: utilise le mapper Redis (DefaultTyping activé), pas le bean Spring Boot
    private final ObjectMapper objectMapper;

    /**
     * Calcule le prix déterministe pour une négociation.
     *
     * @param vendorId      ID du vendeur (non-null)
     * @param articleId     ID de l'article (non-null — guard F-7)
     * @param quantity      Quantité demandée (>= 1)
     * @param sessionId     ID de session pour snapshot (Chaos H5)
     * @return PricingResult avec suggestedPrice, maxDiscount, minAllowedPrice, marginStatus
     * @throws ArticleNotFoundException     si article introuvable (guard F-10)
     * @throws PriceCircuitBreakerException si prix < marge minimale (NFR-9)
     */
    @Transactional
    public PricingResult calculatePrice(String vendorId, String articleId, int quantity, String sessionId) {
        // Guard F-7: articleId null
        Objects.requireNonNull(articleId, "articleId must not be null");
        Objects.requireNonNull(vendorId, "vendorId must not be null");
        // Guard: quantity >= 1 (Story 1.3 Review — Edge Case H-2)
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity must be >= 1, got: " + quantity);
        }

        // 1. Charger catalogue depuis snapshot session ou Redis ou DB
        VendorCatalogue catalogue = loadCatalogueFromCacheOrDb(vendorId, articleId, sessionId);

        if (catalogue == null) {
            log.warn("Article not found: vendorId={}, articleId={}, requestId={}",
                    vendorId, articleId, MDC.get("requestId"));
            throw new ArticleNotFoundException(articleId, vendorId);
        }

        int basePrice = catalogue.getBasePrice();
        BigDecimal marginMin = catalogue.getMarginMin() != null
                ? catalogue.getMarginMin() : BigDecimal.valueOf(8.0);

        // 2. Volume discount depuis volume_breakpoints JSON
        double discountPercent = resolveVolumeDiscount(catalogue.getVolumeBreakpoints(), quantity);
        int suggestedPrice = (int) Math.round(basePrice * (1.0 - discountPercent / 100.0));

        // 3. Calcul marge minimale
        int minAllowedPrice = (int) Math.ceil(basePrice * (1.0 - marginMin.doubleValue() / 100.0));
        int maxDiscount = suggestedPrice - minAllowedPrice;

        // 4. Circuit-breaker NFR-9 — INVIOLABLE
        if (suggestedPrice < minAllowedPrice) {
            log.warn("Circuit breaker triggered: marginStatus=BELOW_MIN, vendorId={}, articleId={}, requestId={}",
                    vendorId, articleId, MDC.get("requestId"));
            // NFR-14: JAMAIS de valeurs de prix dans ce log
            throw new PriceCircuitBreakerException(
                    "Price below minimum vendor margin", vendorId, articleId);
        }

        log.info("Price calculated: marginStatus=WITHIN_RANGE, vendorId={}, articleId={}, qty={}, requestId={}",
                vendorId, articleId, quantity, MDC.get("requestId"));
        // NFR-14: les valeurs numériques suggestedPrice/minAllowedPrice ne sont PAS loggées

        return new PricingResult(suggestedPrice, maxDiscount, minAllowedPrice,
                PricingResult.WITHIN_RANGE, basePrice);
    }

    /**
     * Charge le catalogue depuis (par ordre de priorité) :
     * 1. Snapshot session Redis (Chaos H5 — prix de session figés)
     * 2. Cache Redis général
     * 3. Base de données PostgreSQL (fallback — Chaos H1)
     */
    private VendorCatalogue loadCatalogueFromCacheOrDb(String vendorId, String articleId, String sessionId) {
        // 1. Snapshot session (H5)
        if (sessionId != null) {
            String sessionKey = String.format(CACHE_KEY_SESSION_SNAPSHOT, vendorId, sessionId);
            VendorCatalogue cached = getFromRedis(sessionKey);
            if (cached != null) {
                log.debug("Cache hit (session snapshot): vendorId={}, articleId={}", vendorId, articleId);
                return cached;
            }
        }

        // 2. Cache Redis général
        String catalogueKey = String.format(CACHE_KEY_CATALOGUE, vendorId, articleId);
        VendorCatalogue cached = getFromRedis(catalogueKey);
        if (cached != null) {
            log.debug("Cache hit (catalogue): vendorId={}, articleId={}", vendorId, articleId);
            // Snapshotter pour la session (H5)
            if (sessionId != null) {
                snapshotForSession(vendorId, sessionId, catalogueKey, cached);
            }
            return cached;
        }

        // 3. Fallback PostgreSQL (H1)
        log.debug("Cache miss — querying PostgreSQL: vendorId={}, articleId={}", vendorId, articleId);
        VendorCatalogue fromDb = vendorCatalogueRepository
                .findByVendorIdAndArticleIdAndActiveTrue(vendorId, articleId)
                .orElse(null);

        if (fromDb != null) {
            // Peupler le cache Redis
            putToRedis(catalogueKey, fromDb, Duration.ofHours(1));
            if (sessionId != null) {
                snapshotForSession(vendorId, sessionId, catalogueKey, fromDb);
            }
        }

        return fromDb;
    }

    /**
     * Créer un snapshot de session Redis (Chaos H5).
     * TTL 30min — durée max d'une session de négociation.
     */
    private void snapshotForSession(String vendorId, String sessionId,
                                    String originalKey, VendorCatalogue catalogue) {
        String sessionKey = String.format(CACHE_KEY_SESSION_SNAPSHOT, vendorId, sessionId);
        putToRedis(sessionKey, catalogue, Duration.ofMinutes(30));
        log.debug("Session snapshot created: vendorId={}, sessionId={}", vendorId, sessionId);
    }

    /**
     * Lecture Redis avec fallback discriminant (Story 1.3 — AC-1).
     * Distingue trois catégories d'erreur pour le diagnostic en production :
     * - RedisConnectionFailureException : Redis KO (circuit ouvert) → WARN attendu
     * - IllegalStateException / ClassCastException : schema mismatch → ERROR diagnosticable
     * - Autres : erreur inattendue → WARN avec type complet
     * NFR-14 : aucune valeur de prix dans ces logs.
     */
    private VendorCatalogue getFromRedis(String key) {
        try {
            Object value = redisTemplate.opsForValue().get(key);
            if (value instanceof VendorCatalogue vc) {
                return vc;
            }
            if (value instanceof Map) {
                // Désérialiser depuis Map (JSON Jackson)
                return objectMapper.convertValue(value, VendorCatalogue.class);
            }
            return null;
        } catch (RedisConnectionFailureException e) {
            // Cas normal : Redis KO → fallback PostgreSQL (Chaos H1)
            log.warn("Redis unavailable, falling back to PostgreSQL: requestId={}",
                    MDC.get("requestId"));
            // NFR-14: pas de prix dans ce log
            return null;
        } catch (IllegalStateException | ClassCastException e) {
            // Cas critique : schema mismatch (classe Java changée depuis la mise en cache)
            // Story 1.3 fix : logging ERROR discriminant pour diagnostic rapide
            log.error("Redis schema mismatch detected — cache flush may be required: " +
                      "type={}, requestId={}",
                      e.getClass().getSimpleName(), MDC.get("requestId"));
            // NFR-14: pas de données de prix — type d'exception uniquement
            return null;
        } catch (org.springframework.dao.DataAccessException e) {
            // RedisCommandTimeoutException, LettuceConnectionException, etc.
            log.warn("Redis data access error: type={}, requestId={}",
                    e.getClass().getSimpleName(), MDC.get("requestId"));
            return null;
        } catch (Exception e) {
            // Cas inattendu : log WARN avec type complet pour diagnostic
            log.warn("Redis read error: type={}, requestId={}",
                    e.getClass().getSimpleName(), MDC.get("requestId"));
            return null;
        }
    }

    /**
     * Écriture Redis avec fallback silencieux (Chaos H1).
     * Si Redis KO → le système continue sans cache (dégradation gracieuse).
     */
    private void putToRedis(String key, VendorCatalogue value, Duration ttl) {
        if (value == null) {
            log.warn("Redis write skipped — null value for key={}: requestId={}",
                    key, MDC.get("requestId"));
            return;
        }
        try {
            redisTemplate.opsForValue().set(key, value, ttl);
        } catch (RedisConnectionFailureException e) {
            log.warn("Redis write failed (cache unavailable): key={}, requestId={}",
                    key, MDC.get("requestId"));
            // Fallback silencieux — système opérationnel sans cache
        } catch (Exception e) {
            log.warn("Redis write error: key={}, requestId={}", key, MDC.get("requestId"), e);
        }
    }

    /**
     * Résolution du volume discount depuis volume_breakpoints JSON.
     * Format: [{"qty": 10, "discount": 2}, {"qty": 25, "discount": 5}]
     *
     * Sélectionne le breakpoint avec qty <= quantity (le plus élevé applicable).
     * Si aucun breakpoint applicable → discount = 0%.
     */
    double resolveVolumeDiscount(String volumeBreakpointsJson, int quantity) {
        if (volumeBreakpointsJson == null || volumeBreakpointsJson.isBlank()) {
            return 0.0;
        }
        try {
            List<Map<String, Object>> breakpoints = objectMapper.readValue(
                    volumeBreakpointsJson,
                    new TypeReference<>() {}
            );
            return breakpoints.stream()
                    .filter(bp -> {
                        Object qtyObj = bp.get("qty");
                        if (qtyObj == null) return false;
                        int bpQty = toInt(qtyObj);
                        return bpQty <= quantity;
                    })
                    // F-4: getSafeQty() évite le NPE dans le comparateur .max()
                    .max(Comparator.comparingInt(bp -> getSafeQty(bp)))
                    .map(bp -> {
                        Object discountObj = bp.get("discount");
                        if (discountObj == null) return 0.0;
                        return ((Number) discountObj).doubleValue();
                    })
                    .orElse(0.0);
        } catch (Exception e) {
            log.warn("Failed to parse volume_breakpoints JSON, applying 0% discount: {}",
                    e.getMessage());
            return 0.0;
        }
    }

    /**
     * Invalide le cache Redis pour un article donné (ex: mise à jour admin).
     * Les exceptions sont propagées au controller pour gestion HTTP 500.
     *
     * @return true si la clé existait et a été supprimée, false sinon
     * @throws org.springframework.dao.DataAccessException si Redis est KO
     */
    public Boolean invalidateCatalogue(String vendorId, String articleId) {
        String key = String.format(CACHE_KEY_CATALOGUE, vendorId, articleId);
        Boolean deleted = redisTemplate.delete(key);
        log.info("Cache invalidated: vendorId={}, articleId={}, deleted={}",
                vendorId, articleId, deleted);
        return deleted != null && deleted;
    }

    /**
     * F-4: Extraction sécurisée de qty depuis un breakpoint Map.
     * Évite le NPE dans le comparateur .max() si qty est null après le filtre.
     */
    private int getSafeQty(Map<String, Object> bp) {
        Object qty = bp.get("qty");
        return qty != null ? toInt(qty) : 0;
    }

    /**
     * Conversion robuste d'une valeur JSON qty en entier.
     * Gère à la fois les nombres JSON (Integer, Long) et les chaînes numériques.
     */
    private int toInt(Object value) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException e) {
                log.warn("Cannot parse qty as integer: '{}'", s);
                return 0;
            }
        }
        return 0;
    }
}
