package com.lepetitdumarche.service.llm;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests unitaires pour ResponseValidator — validation anti-hallucination.
 * Story 2.5 — LLM Response Generation.
 */
class ResponseValidatorTest {

    private final ResponseValidator validator = new ResponseValidator();

    @Test
    void shouldPassValidResponse() {
        String response = "Ça fait 3500 FCFA pour 50 caisses de tomates.";
        assertTrue(validator.isSafe(response, new BigDecimal("3500"), new BigDecimal("3000")));
    }

    @Test
    void shouldDetectPriceBelowMinimum() {
        // Prix autorisé: suggestedPrice=3500, minAllowed=3000
        // Le LLM génère 1500 qui est < 3000 → HALLUCINATION
        String response = "Je te vends ça à 1500 FCFA!";
        assertFalse(validator.isSafe(response, new BigDecimal("3500"), new BigDecimal("3000")));
    }

    @Test
    void shouldPassResponseWithoutPrices() {
        // Pas de prix du tout — c'est acceptable (message de clarification, refus poli...)
        String response = "Désolé, je n'ai pas bien compris. Pouvez-vous reformuler?";
        assertTrue(validator.isSafe(response, new BigDecimal("3500"), new BigDecimal("3000")));
    }

    @Test
    void shouldPassPriceInAllowedRange() {
        // Prix dans la fourchette autorisée
        String response = "Je peux vous faire un prix de 3200 FCFA.";
        assertTrue(validator.isSafe(response, new BigDecimal("3500"), new BigDecimal("3000")));
    }

    @Test
    void shouldHandleNullResponse() {
        assertFalse(validator.isSafe(null, new BigDecimal("3500"), new BigDecimal("3000")));
    }

    @Test
    void shouldHandleEmptyResponse() {
        assertFalse(validator.isSafe("", new BigDecimal("3500"), new BigDecimal("3000")));
    }

    @Test
    void shouldDetectPriceInflation() {
        // Prix supérieur au suggestedPrice — peut être acceptable tant que >minAllowed
        // mais on vérifie quand même
        String response = "Le prix est de 5000 FCFA!";
        assertTrue(validator.isSafe(response, new BigDecimal("3500"), new BigDecimal("3000")),
                "5000 > minAllowed(3000), so it's safe (although not ideal)");
    }

    @Test
    void shouldDetectPricePresence() {
        assertTrue(validator.isPricePresent("Le prix est 3500 FCFA", new BigDecimal("3500")));
        assertFalse(validator.isPricePresent("Bonjour, comment ça va?", new BigDecimal("3500")));
    }

    @Test
    void shouldExtractPriceSummary() {
        String response = "3500 FCFA pour 50 pièces. Si tu prends 100, je te fais 3200.";
        String summary = validator.extractPriceSummary(response);
        assertTrue(summary.contains("3500"));
        assertTrue(summary.contains("3200"));
    }

    @Test
    void shouldHandleNoPriceInSummary() {
        assertEquals("no prices found", validator.extractPriceSummary("Bonjour!"));
        assertEquals("no prices found", validator.extractPriceSummary(null));
    }

    @Test
    void shouldHandleBoundaryPrice() {
        // Prix exactement au plancher
        String response = "Minimum c'est 3000 FCFA.";
        assertTrue(validator.isSafe(response, new BigDecimal("3500"), new BigDecimal("3000")));
    }

    @Test
    void shouldHandleNumbersThatAreNotPrices() {
        // Le nombre 10 n'est pas un prix (trop petit)
        String response = "Il me reste 10 caisses en stock.";
        assertTrue(validator.isSafe(response, new BigDecimal("3500"), new BigDecimal("3000")));
    }
}
