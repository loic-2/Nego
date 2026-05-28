package com.lepetitdumarche.api.dto;

/**
 * OTP Response DTO — réponse à POST /api/v1/auth/request-otp
 */
public record OtpResponse(
    String message
) {}
