package com.lepetitdumarche.service;

import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.exception.CityExtractionFailedException;
import com.lepetitdumarche.exception.CityNotInServiceAreaException;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.repository.VendorRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.*;
import java.util.stream.Collectors;

/**
 * CityRoutingService — Extraction et validation de ville de livraison (FR-15).
 *
 * Responsabilités :
 * 1. Extraire le code ville depuis une adresse de livraison (mots-clés camerounais)
 * 2. Valider que la ville extraite est dans la zone de service du vendeur
 * 3. Fournir la liste des villes desservies par un vendeur
 *
 * Stratégie : correspondance par mots-clés (noms de villes et quartiers camerounais).
 * Pas de NLP — les adresses sont courtes et les noms de ville sont assez distinctifs.
 *
 * NFR-14 : les adresses ne sont jamais loggées en clair (hashées).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CityRoutingService {

    private final VendorRepository vendorRepository;

    /**
     * Mapping des mots-clés d'adresse → code ville normalisé.
     * Ordre important : les villes avec plus de mots-clés en premier pour prioriser.
     */
    private static final LinkedHashMap<String, List<String>> CITY_KEYWORD_MAP = new LinkedHashMap<>();

    static {
        CITY_KEYWORD_MAP.put("YAOUNDE", List.of(
                "yaounde", "yaoundé", "yde", "mendong", "mfoundi", "nkol", "biyem",
                "mokolo", "mvan", "ekounou", "odza", "ngousso"));
        CITY_KEYWORD_MAP.put("DOUALA", List.of(
                "douala", "doula", "dla", "akwa", "bonapriso", "bonanjo",
                "makepe", "ndogbong", "bepanda", "bépanda", "deido"));
        CITY_KEYWORD_MAP.put("BAFOUSSAM", List.of(
                "bafoussam", "bafsam"));
        CITY_KEYWORD_MAP.put("BAMENDA", List.of(
                "bamenda", "bam"));
        CITY_KEYWORD_MAP.put("GAROUA", List.of(
                "garoua", "gar"));
        CITY_KEYWORD_MAP.put("MAROUA", List.of(
                "maroua", "mar"));
        CITY_KEYWORD_MAP.put("LIMBE", List.of(
                "limbe", "limbé", "lim"));
        CITY_KEYWORD_MAP.put("KRIBI", List.of(
                "kribi", "kri"));
        CITY_KEYWORD_MAP.put("EBOLOWA", List.of(
                "ebolowa", "ebo"));
        CITY_KEYWORD_MAP.put("BERTOUA", List.of(
                "bertoua", "ber"));
        CITY_KEYWORD_MAP.put("NGAOUNDERE", List.of(
                "ngaoundere", "ngaoundéré", "nga"));
    }

    /**
     * Extrait et valide le code ville depuis une adresse de livraison.
     *
     * @param deliveryAddress adresse complète saisie par le client
     * @param vendorId        identifiant du vendeur
     * @return le code ville normalisé (ex: "YAOUNDE", "DOUALA")
     * @throws CityNotInServiceAreaException si la ville n'est pas dans service_cities
     * @throws CityExtractionFailedException si aucune ville n'est détectable
     */
    public String extractAndValidateCity(String deliveryAddress, String vendorId) {
        if (deliveryAddress == null || deliveryAddress.isBlank()) {
            throw new CityExtractionFailedException("Adresse vide");
        }

        String addressHash = addressHash(deliveryAddress);

        // 1. Normaliser l'adresse : minuscules, sans accents, trim
        String normalized = normalize(deliveryAddress);

        // 2. Chercher une correspondance de ville (mot entier, pas substring)
        String detectedCity = null;
        for (Map.Entry<String, List<String>> entry : CITY_KEYWORD_MAP.entrySet()) {
            for (String keyword : entry.getValue()) {
                // Word boundary matching: le mot-clé doit apparaître comme mot entier
                // dans l'adresse (évite "marche" → "mar" pour Maroua)
                if (containsWord(normalized, keyword)) {
                    detectedCity = entry.getKey();
                    break;
                }
            }
            if (detectedCity != null) break;
        }

        if (detectedCity == null) {
            log.info("CITY_EXTRACTION_FAILED: vendorId={}, addressHash={}", vendorId, addressHash);
            throw new CityExtractionFailedException(deliveryAddress);
        }

        // 3. Valider que la ville est dans la zone de service
        List<String> serviceCities = getServiceCities(vendorId);

        if (!serviceCities.contains(detectedCity)) {
            log.info("CITY_NOT_IN_SERVICE_AREA: vendorId={}, detectedCity={}, serviceCities={}",
                    vendorId, detectedCity, serviceCities);
            throw new CityNotInServiceAreaException(detectedCity, serviceCities);
        }

        log.info("CITY_EXTRACTED: vendorId={}, addressHash={}, detectedCity={}",
                vendorId, addressHash, detectedCity);

        return detectedCity;
    }

    /**
     * Récupère la liste des villes desservies par un vendeur.
     * La primary_city est toujours incluse implicitement.
     *
     * @param vendorId identifiant du vendeur
     * @return liste des noms de ville normalisés (majuscules, sans accents)
     */
    public List<String> getServiceCities(String vendorId) {
        Vendor vendor = vendorRepository.findById(vendorId)
                .orElseThrow(() -> new VendorNotFoundException(vendorId));

        Set<String> cities = new LinkedHashSet<>();

        // primary_city est toujours dans la zone de service
        if (vendor.getPrimaryCity() != null && !vendor.getPrimaryCity().isBlank()) {
            cities.add(normalize(vendor.getPrimaryCity()).toUpperCase());
        }

        // Ajouter les service_cities du JSON
        String serviceCitiesJson = vendor.getServiceCities();
        if (serviceCitiesJson != null && !serviceCitiesJson.isBlank()) {
            try {
                List<String> parsed = parseJsonArray(serviceCitiesJson);
                for (String city : parsed) {
                    if (city != null && !city.isBlank()) {
                        cities.add(normalize(city).toUpperCase());
                    }
                }
            } catch (Exception e) {
                log.warn("CITY_PARSE_ERROR: vendorId={}, serviceCities={}, error={}",
                        vendorId, serviceCitiesJson, e.getMessage());
            }
        }

        return new ArrayList<>(cities);
    }

    // ──────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────

    /**
     * Normalise une chaîne : minuscules, sans accents, trim.
     */
    static String normalize(String input) {
        if (input == null) return "";
        String noAccents = Normalizer.normalize(input, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        return noAccents.toLowerCase().trim();
    }

    /**
     * Hash simple pour le logging NFR-14 compliant.
     */
    private String addressHash(String address) {
        return Integer.toHexString(address.toLowerCase().hashCode());
    }

    /**
     * Parse un tableau JSON simple de strings (ex: ["Yaoundé", "Douala"]).
     * Évite une dépendance Jackson lourde pour ce cas simple.
     */
    static List<String> parseJsonArray(String json) {
        if (json == null || json.isBlank()) return List.of();
        String cleaned = json.trim();
        if (cleaned.startsWith("[") && cleaned.endsWith("]")) {
            cleaned = cleaned.substring(1, cleaned.length() - 1);
        }
        try {
            return Arrays.stream(cleaned.split(","))
                    .map(String::trim)
                    .map(s -> s.replaceAll("^[\"']", "").replaceAll("[\"']$", ""))
                    .filter(s -> !s.isEmpty())
                    .collect(Collectors.toList());
        } catch (Exception e) {
            throw new RuntimeException("Échec du parsing service_cities JSON: " + json, e);
        }
    }

    /**
     * Vérifie si un mot-clé apparaît comme mot entier dans le texte.
     * Évite les faux positifs comme "marche" → "mar" (Maroua) ou "limbe" → "lim" (Limbe + limite).
     * Pour les mots-clés multi-mots (ex: quartiers), cherche l'expression entière.
     */
    static boolean containsWord(String text, String keyword) {
        if (text == null || keyword == null) return false;
        // Construit un pattern qui correspond au mot-clé comme mot entier
        // \Q et \E pour échapper les caractères spéciaux regex dans le mot-clé
        String pattern = "(?<!\\p{L})" + java.util.regex.Pattern.quote(keyword) + "(?!\\p{L})";
        return java.util.regex.Pattern.compile(pattern).matcher(text).find();
    }
}
