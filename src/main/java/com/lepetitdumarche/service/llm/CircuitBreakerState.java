package com.lepetitdumarche.service.llm;

/**
 * États du circuit-breaker interne pour les clients LLM.
 * Story 2.5 — LLM Response Generation.
 *
 * CLOSED  → Fonctionnement normal, appels autorisés
 * OPEN    → Circuit ouvert après 3 échecs consécutifs, appels bloqués
 * HALF_OPEN → Après 30s d'état OPEN, autorise 1 appel test pour vérifier la reprise
 */
public enum CircuitBreakerState {
    CLOSED,
    OPEN,
    HALF_OPEN
}
