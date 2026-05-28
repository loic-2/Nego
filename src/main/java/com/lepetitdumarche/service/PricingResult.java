package com.lepetitdumarche.service;

/**
 * PricingResult — Résultat du calcul de prix déterministe (Story 1.2).
 *
 * Contient toutes les données de décision de prix sans logique métier.
 * NFR-14: NE PAS logger les champs de prix directement.
 *
 * @param suggestedPrice    Prix suggéré après volume discount (entier FCFA)
 * @param maxDiscount       Remise maximale possible = suggestedPrice - minAllowedPrice
 * @param minAllowedPrice   Prix minimum autorisé (= basePrice × (1 - marginMin/100))
 * @param marginStatus      WITHIN_RANGE | BELOW_MIN
 * @param basePrice         Prix de base du catalogue (pour persister en DB)
 */
public record PricingResult(
    int suggestedPrice,
    int maxDiscount,
    int minAllowedPrice,
    String marginStatus,
    int basePrice
) {
    public static final String WITHIN_RANGE = "WITHIN_RANGE";
    public static final String BELOW_MIN = "BELOW_MIN";

    public boolean isApproved() {
        return WITHIN_RANGE.equals(marginStatus);
    }
}
