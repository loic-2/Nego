package com.lepetitdumarche.api.dto;

/**
 * Auth Token Response DTO — réponse à POST /api/v1/auth/verify-otp
 */
public record AuthTokenResponse(
    String token,
    long expiresIn,
    String vendorId
) {}
