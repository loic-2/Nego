package com.lepetitdumarche.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.controller.NegotiateController;
import com.lepetitdumarche.api.dto.NegotiateRequest;
import com.lepetitdumarche.domain.Negotiation;
import com.lepetitdumarche.service.NegotiationService;
import com.lepetitdumarche.service.NegotiationService.NegotiationOutcome;
import com.lepetitdumarche.service.PricingResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * NegotiateControllerIntegrationTest — AC-4 (Story 1.2).
 *
 * Tests WebMvcTest — NegotiationService mocké.
 * Vérifie : HTTP 200, structure PricingResponse, headers.
 */
@WebMvcTest(NegotiateController.class)
@Import(TestSecurityConfig.class)
class NegotiateControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private NegotiationService negotiationService;

    @Test
    void negotiate_happyPath_returns200WithPricingResponse() throws Exception {
        // Arrange
        NegotiateRequest request = NegotiateRequest.builder()
                .clientId("client-001").vendorId("vendor-001").message("riz")
                .messageType("text").phoneNumber("+237670000001").language("Français").build();

        Negotiation negotiation = buildNegotiation(1L, "riz", 1, "APPROVED", 45);
        PricingResult pricing = new PricingResult(4000, 320, 3680, PricingResult.WITHIN_RANGE, 4000);
        NegotiationOutcome outcome = new NegotiationOutcome(negotiation, pricing);

        when(negotiationService.processNegotiation(
                anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyInt()
        )).thenReturn(outcome);

        // Act & Assert
        mockMvc.perform(post("/api/v1/negotiate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.negotiationId").value("neg_1"))
                .andExpect(jsonPath("$.data.articleDetected").value("riz"))
                .andExpect(jsonPath("$.data.suggestedPrice").value(4000))
                .andExpect(jsonPath("$.data.maxDiscount").value(320))
                .andExpect(jsonPath("$.data.minAllowedPrice").value(3680))
                .andExpect(jsonPath("$.data.variableDelaySeconds").value(45))
                .andExpect(jsonPath("$.data.llmResponse").doesNotExist())  // Story 2.5
                .andExpect(jsonPath("$.requestId").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void negotiate_validRequest_containsEstimatedTotalDelay() throws Exception {
        Negotiation negotiation = buildNegotiation(2L, "tomate", 5, "APPROVED", 90);
        PricingResult pricing = new PricingResult(800, 64, 736, PricingResult.WITHIN_RANGE, 800);
        when(negotiationService.processNegotiation(any(), any(), any(), any(), any(), any(), any(), anyInt()))
                .thenReturn(new NegotiationOutcome(negotiation, pricing));

        NegotiateRequest req = NegotiateRequest.builder()
                .clientId("c1").vendorId("v1").message("tomate")
                .messageType("text").phoneNumber("+237670001").language("Français").build();

        mockMvc.perform(post("/api/v1/negotiate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.estimatedTotalDelay").value("90s variable delay — n8n Wait node"));
    }

    private Negotiation buildNegotiation(Long id, String articleId, int qty,
                                          String decision, int delaySeconds) {
        Negotiation n = new Negotiation();
        // Utilise la réflexion pour setter l'ID (généré par DB) — workaround en test
        try {
            var field = Negotiation.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(n, id);
        } catch (Exception ignored) {}
        n.setArticleId(articleId);
        n.setQuantityRequested(qty);
        n.setPricingDecision(decision);
        n.setMarginStatus(PricingResult.WITHIN_RANGE);
        n.setVariableDelaySeconds(delaySeconds);
        return n;
    }
}
