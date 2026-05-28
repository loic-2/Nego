package com.lepetitdumarche.service;

/**
 * ToneBaselineLockedException — Levée quand une tentative de modification
 * du toneBaseline d'un persona déjà verrouillé est effectuée.
 *
 * Doit être mappée en HTTP 409 CONFLICT par le controller.
 */
public class ToneBaselineLockedException extends RuntimeException {

    public ToneBaselineLockedException(String message) {
        super(message);
    }
}
