package com.lepetitdumarche.service.llm;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validateur anti-hallucination post-génération LLM. (ARCH-1, NFR-9)
 * Story 2.5 — LLM Response Generation.
 *
 * Scanne TOUTES les réponses LLM pour détecter des prix non autorisés.
 * C'est la DERNIÈRE LIGNE DE DÉFENSE avant l'envoi au client.
 *
 * Si une hallucination est détectée, la réponse N'EST PAS envoyée.
 */
@Slf4j
@Component
public class ResponseValidator {

    /**
     * Regex pour extraire les nombres potentiellement des prix FCFA.
     * Cherche les nombres de 3 à 6 chiffres (100 à 999999).
     */
    private static final Pattern PRICE_PATTERN = Pattern.compile("\\b(\\d{3,6})\\b");

    /**
     * Valide que la réponse LLM ne contient PAS de prix non autorisé.
     *
     * @param responseText   Texte généré par le LLM
     * @param suggestedPrice Prix suggéré par le moteur de pricing
     * @param minAllowedPrice Prix plancher absolu
     * @return true si la réponse est safe, false si hallucination détectée
     */
    public boolean isSafe(String responseText, BigDecimal suggestedPrice, BigDecimal minAllowedPrice) {
        if (responseText == null || responseText.isBlank()) {
            log.warn("VALIDATION: Empty response — treating as unsafe");
            return false;
        }

        Matcher matcher = PRICE_PATTERN.matcher(responseText);
        boolean foundPriceInRange = false;

        while (matcher.find()) {
            String numberStr = matcher.group(1);
            try {
                BigDecimal foundPrice = new BigDecimal(numberStr);

                // Vérifier si ce nombre est un prix non autorisé
                if (foundPrice.compareTo(minAllowedPrice) < 0) {
                    log.error("PRICE_HALLUCINATION: Found price {} FCFA < min_allowed {} FCFA",
                            foundPrice, minAllowedPrice);
                    return false; // Hallucination — prix en dessous du plancher
                }

                // Vérifier si le prix est dans la fourchette autorisée
                if (foundPrice.compareTo(minAllowedPrice) >= 0
                        && foundPrice.compareTo(suggestedPrice) <= 0) {
                    foundPriceInRange = true;
                }

            } catch (NumberFormatException e) {
                // Ignorer les nombres non parsables
            }
        }

        // Vérifier que le prix suggéré apparaît bien dans la réponse
        if (!foundPriceInRange) {
            log.warn("PRICE_MISSING: suggested_price {} not found in response", suggestedPrice);
            // On ne bloque PAS pour ça — certains messages (clarification, refus poli) n'ont pas de prix
            // Mais on log un warning pour suivi
        }

        return true;
    }

    /**
     * Vérifie si le prix suggéré apparaît dans la réponse.
     * Utilisé pour détecter les cas où le LLM ignore complètement le prix fourni.
     */
    public boolean isPricePresent(String responseText, BigDecimal suggestedPrice) {
        if (responseText == null || suggestedPrice == null) {
            return false;
        }
        return responseText.contains(suggestedPrice.toString());
    }

    /**
     * Extrait tous les nombres qui ressemblent à des prix FCFA de la réponse.
     * Utilisé pour le debug et le logging (jamais stocké en clair).
     */
    public String extractPriceSummary(String responseText) {
        if (responseText == null || responseText.isBlank()) {
            return "no prices found";
        }

        Matcher matcher = PRICE_PATTERN.matcher(responseText);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        while (matcher.find() && count < 5) {
            if (count > 0) sb.append(", ");
            sb.append(matcher.group(1));
            count++;
        }

        return count == 0 ? "no prices found" : sb.toString() + (count >= 5 ? ", ..." : "");
    }
}
