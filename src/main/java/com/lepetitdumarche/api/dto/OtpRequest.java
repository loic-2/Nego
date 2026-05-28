package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * OTP Request DTO — POST /api/v1/auth/request-otp
 */
public record OtpRequest(
    @NotBlank(message = "vendorId is required")
    @Size(max = 50, message = "vendorId must not exceed 50 characters")
    String vendorId
) {}
