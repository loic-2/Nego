package com.lepetitdumarche.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.controller.NegotiateController;
import com.lepetitdumarche.api.dto.NegotiateRequest;
import com.lepetitdumarche.exception.ArticleNotFoundException;
import com.lepetitdumarche.exception.PriceCircuitBreakerException;
import com.lepetitdumarche.service.NegotiationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * NegotiateControllerCircuitBreakerTest — AC-4 (circuit-breaker flow) + AC-6 (AC-article not found).
 *
 * Vérifie les réponses HTTP 400 (circuit-breaker) et HTTP 404 (article not found).
 */
@WebMvcTest(NegotiateController.class)
@Import(TestSecurityConfig.class)
class NegotiateControllerCircuitBreakerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private NegotiationService negotiationService;

    @Test
    void negotiate_circuitBreaker_returns400WithErrorCode() throws Exception {
        when(negotiationService.processNegotiation(any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenThrow(new PriceCircuitBreakerException(
                        "Price below minimum vendor margin", "vendor-001", "riz"));
        // Audit est appelé sur rejet
        doNothing().when(negotiationService)
                .persistRejectionAudit(anyString(), anyString(), anyString(), anyString());

        NegotiateRequest req = NegotiateRequest.builder()
                .clientId("c1").vendorId("vendor-001").message("riz")
                .messageType("text").phoneNumber("+237670001").language("fr").build();

        mockMvc.perform(post("/api/v1/negotiate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PRICING_CIRCUIT_BREAKER"))
                .andExpect(jsonPath("$.error.clientMessage").value("Désolé, ce prix n'est pas possible"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void negotiate_articleNotFound_returns404() throws Exception {
        when(negotiationService.processNegotiation(any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenThrow(new ArticleNotFoundException("article-inconnu", "vendor-001"));

        NegotiateRequest req2 = NegotiateRequest.builder()
                .clientId("c1").vendorId("vendor-001").message("article-inconnu")
                .messageType("text").phoneNumber("+237670001").language("fr").build();

        mockMvc.perform(post("/api/v1/negotiate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req2)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("ARTICLE_NOT_FOUND"))
                .andExpect(jsonPath("$.error.clientMessage").value("Désolé, article introuvable"));
    }

    @Test
    void negotiate_circuitBreaker_auditLogIsCreated() throws Exception {
        when(negotiationService.processNegotiation(any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenThrow(new PriceCircuitBreakerException(
                        "Price below minimum vendor margin", "vendor-001", "riz"));
        doNothing().when(negotiationService)
                .persistRejectionAudit(anyString(), anyString(), anyString(), anyString());

        NegotiateRequest req3 = NegotiateRequest.builder()
                .clientId("c1").vendorId("vendor-001").message("riz")
                .messageType("text").phoneNumber("+237670001").language("fr").build();

        mockMvc.perform(post("/api/v1/negotiate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req3)))
                .andExpect(status().isBadRequest());

        // Vérifie que persistRejectionAudit a bien été appelé (NFR-14 — audit du rejet)
        verify(negotiationService).persistRejectionAudit(
                eq("vendor-001"), eq("c1"), anyString(), anyString());
    }
}
