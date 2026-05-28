package com.lepetitdumarche.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.controller.AuthController;
import com.lepetitdumarche.api.dto.OtpRequest;
import com.lepetitdumarche.api.dto.OtpVerifyRequest;
import com.lepetitdumarche.exception.OtpExpiredException;
import com.lepetitdumarche.exception.OtpInvalidException;
import com.lepetitdumarche.exception.OtpLockedException;
import com.lepetitdumarche.exception.OtpRateLimitExceededException;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * OtpAuthenticationIntegrationTest — AC-8 (Story 1.4).
 *
 * Tests du flow OTP complet via MockMvc avec AuthService mocké.
 * Vérifie : request OTP, verify OTP, JWT token, cas d'erreur.
 * Utilise une configuration de sécurité qui ne charge PAS SecurityConfig
 * (pas d'AuthService réel dans le contexte) pour éviter les interférences.
 */
@WebMvcTest(controllers = AuthController.class,
            properties = {"spring.main.allow-bean-definition-overriding=true"})
@Import(TestSecurityConfig.class)
class OtpAuthenticationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private AuthService authService;

    @Test
    void requestOtp_happyPath_returns200WithMessage() throws Exception {
        // Arrange
        doNothing().when(authService).requestOtp("vendor-001");

        // Act & Assert
        mockMvc.perform(post("/api/v1/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new OtpRequest("vendor-001"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.message").value("OTP envoyé au numéro enregistré"))
                .andExpect(jsonPath("$.requestId").exists());
    }

    @Test
    void verifyOtp_happyPath_returns200WithToken() throws Exception {
        // Arrange
        when(authService.verifyOtp("vendor-001", "123456")).thenReturn("eyJhbGciOiJIUzI1NiJ9.test-token");

        // Act & Assert
        mockMvc.perform(post("/api/v1/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new OtpVerifyRequest("vendor-001", "123456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.token").value("eyJhbGciOiJIUzI1NiJ9.test-token"))
                .andExpect(jsonPath("$.data.expiresIn").value(86400))
                .andExpect(jsonPath("$.data.vendorId").value("vendor-001"))
                .andExpect(jsonPath("$.requestId").exists());
    }

    @Test
    void requestOtp_vendorNotFound_returns404() throws Exception {
        // Arrange
        doThrow(new VendorNotFoundException("vendor-inconnu")).when(authService).requestOtp("vendor-inconnu");

        // Act & Assert
        mockMvc.perform(post("/api/v1/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new OtpRequest("vendor-inconnu"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VENDOR_NOT_FOUND"));
    }

    @Test
    void requestOtp_rateLimited_returns429() throws Exception {
        // Arrange
        doThrow(new OtpRateLimitExceededException("vendor-001")).when(authService).requestOtp("vendor-001");

        // Act & Assert
        mockMvc.perform(post("/api/v1/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new OtpRequest("vendor-001"))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("OTP_RATE_LIMITED"));
    }

    @Test
    void verifyOtp_expired_returns401() throws Exception {
        // Arrange
        when(authService.verifyOtp("vendor-001", "000000")).thenThrow(new OtpExpiredException("vendor-001"));

        // Act & Assert
        mockMvc.perform(post("/api/v1/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new OtpVerifyRequest("vendor-001", "000000"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("OTP_EXPIRED"));
    }

    @Test
    void verifyOtp_invalid_returns401WithRemainingAttempts() throws Exception {
        // Arrange
        when(authService.verifyOtp("vendor-001", "wrongx")).thenThrow(new OtpInvalidException("vendor-001", 2));

        // Act & Assert
        mockMvc.perform(post("/api/v1/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new OtpVerifyRequest("vendor-001", "wrongx"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("OTP_INVALID"))
                .andExpect(jsonPath("$.error.message").value("Code incorrect. 2 tentative(s) restante(s)"));
    }

    @Test
    void verifyOtp_locked_returns401() throws Exception {
        // Arrange
        when(authService.verifyOtp("vendor-001", "locked")).thenThrow(new OtpLockedException("vendor-001"));

        // Act & Assert
        mockMvc.perform(post("/api/v1/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new OtpVerifyRequest("vendor-001", "locked"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("OTP_LOCKED"));
    }

    @Test
    void requestOtp_invalidInput_returns400() throws Exception {
        // Act — vendorId vide
        mockMvc.perform(post("/api/v1/auth/request-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new OtpRequest(""))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void verifyOtp_invalidOtpLength_returns400() throws Exception {
        // Act — OTP trop court (5 caractères au lieu de 6)
        mockMvc.perform(post("/api/v1/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new OtpVerifyRequest("vendor-001", "12345"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void verifyOtp_emptyBody_returns400() throws Exception {
        // Act — body vide
        mockMvc.perform(post("/api/v1/auth/verify-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
    }
}
