package com.lepetitdumarche.exception;

/**
 * Levée quand un endpoint protégé est appelé sans JWT valide.
 * Story 1.4 — AC-3 : OTP Authentication Filter.
 */
public class UnauthorizedException extends RuntimeException {
    public UnauthorizedException(String message) {
        super(message);
    }
}
