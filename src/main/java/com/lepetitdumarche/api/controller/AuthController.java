package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.*;
import com.lepetitdumarche.exception.*;
import com.lepetitdumarche.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * AuthController — Endpoints d'authentification OTP (Story 1.4 AC-2).
 *
 * POST /api/v1/auth/request-otp — Demander un code OTP
 * POST /api/v1/auth/verify-otp  — Vérifier le code OTP et obtenir un JWT
 *
 * NFR-12 : OTP-based authentication
 * NFR-14 : Aucun code OTP dans les logs
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    /**
     * Request a 6-digit OTP for the given vendor.
     * OTP is stored in Redis with 5-minute TTL.
     *
     * @param request OtpRequest { vendorId }
     * @return 200 OK with success message, 404 if vendor not found, 429 if rate limited
     */
    @PostMapping("/request-otp")
    public ResponseEntity<ApiResponse<OtpResponse>> requestOtp(
            @Valid @RequestBody OtpRequest request) {
        String requestId = MDC.get("requestId");

        try {
            authService.requestOtp(request.vendorId());
            OtpResponse data = new OtpResponse("OTP envoyé au numéro enregistré");
            return ResponseEntity.ok(ApiResponse.success(data, requestId));
        } catch (VendorNotFoundException ex) {
            log.warn("OTP request failed — vendor not found: vendorId={}", request.vendorId());
            ApiError error = new ApiError("VENDOR_NOT_FOUND", "Vendeur introuvable", "Vendeur introuvable");
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(error, requestId));
        } catch (OtpRateLimitExceededException ex) {
            log.warn("OTP request rate limited: vendorId={}", request.vendorId());
            ApiError error = new ApiError("OTP_RATE_LIMITED",
                    "Trop de demandes OTP. Réessayez dans 10 minutes.",
                    "Trop de demandes. Réessayez plus tard.");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(ApiResponse.error(error, requestId));
        }
    }

    /**
     * Verify an OTP code and receive a JWT token.
     *
     * @param request OtpVerifyRequest { vendorId, otp }
     * @return 200 OK with JWT token, 401 on invalid/expired/locked OTP
     */
    @PostMapping("/verify-otp")
    public ResponseEntity<ApiResponse<AuthTokenResponse>> verifyOtp(
            @Valid @RequestBody OtpVerifyRequest request) {
        String requestId = MDC.get("requestId");

        try {
            String token = authService.verifyOtp(request.vendorId(), request.otp());
            AuthTokenResponse data = new AuthTokenResponse(token, 86400L, request.vendorId());
            return ResponseEntity.ok(ApiResponse.success(data, requestId));
        } catch (OtpExpiredException ex) {
            ApiError error = new ApiError("OTP_EXPIRED",
                    "Code expiré, demandez un nouveau code",
                    "Code expiré, demandez un nouveau code");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error(error, requestId));
        } catch (OtpInvalidException ex) {
            ApiError error = new ApiError("OTP_INVALID",
                    "Code incorrect. " + ex.getRemainingAttempts() + " tentative(s) restante(s)",
                    "Code incorrect");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error(error, requestId));
        } catch (OtpLockedException ex) {
            ApiError error = new ApiError("OTP_LOCKED",
                    "Trop de tentatives, demandez un nouveau code",
                    "Trop de tentatives, demandez un nouveau code");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error(error, requestId));
        }
    }
}
