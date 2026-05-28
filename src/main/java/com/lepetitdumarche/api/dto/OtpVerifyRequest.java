package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * OTP Verify Request DTO — POST /api/v1/auth/verify-otp
 */
public record OtpVerifyRequest(
    @NotBlank(message = "vendorId is required")
    @Size(max = 50, message = "vendorId must not exceed 50 characters")
    String vendorId,

    @NotBlank(message = "otp is required")
    @Size(min = 6, max = 6, message = "otp must be exactly 6 characters")
    String otp
) {}
