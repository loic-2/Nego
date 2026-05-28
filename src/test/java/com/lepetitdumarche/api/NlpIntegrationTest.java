package com.lepetitdumarche.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.controller.NlpController;
import com.lepetitdumarche.api.dto.NlpExtractionData;
import com.lepetitdumarche.api.dto.NlpExtractionRequest;
import com.lepetitdumarche.exception.ConversationNotFoundException;
import com.lepetitdumarche.service.NlpExtractionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * NlpIntegrationTest — Tests d'intégration WebMvcTest pour NlpController (Story 2.3).
 *
 * AC-6a à AC-6k : couverture REST complète avec service mocké.
 */
@WebMvcTest(NlpController.class)
@Import(TestSecurityConfig.class)
@DisplayName("NlpController — Tests d'Intégration")
class NlpIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private NlpExtractionService nlpExtractionService;

    private static final String CLIENT_ID = "+237670123456@s.whatsapp.net";
    private static final String VENDOR_ID = "vendor_001";
    private static final Long CONVERSATION_ID = 42L;

    // ── AC-6a : Successful extraction ──

    @Test
    @DisplayName("AC-6a: Extraction réussie → 200 avec articleId et quantity")
    void extractArticleAndQuantitySuccess() throws Exception {
        NlpExtractionRequest req = buildRequest("Combien pour 50 tomates ?");

        NlpExtractionData data = NlpExtractionData.builder()
                .conversationId(CONVERSATION_ID)
                .articleId("tomate_caisse")
                .articleName("Tomate (caisse)")
                .quantity(50)
                .intent("inquiry")
                .detectedLanguage("fr")
                .clientSegment("street")
                .confidence(0.92)
                .extractedWords(Map.of("articleReference", "tomates", "quantityReference", "50"))
                .needsClarification(false)
                .build();

        when(nlpExtractionService.extractIntent(any())).thenReturn(data);

        mockMvc.perform(post("/api/v1/nlp/extract")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.articleId").value("tomate_caisse"))
                .andExpect(jsonPath("$.data.quantity").value(50))
                .andExpect(jsonPath("$.data.intent").value("inquiry"))
                .andExpect(jsonPath("$.data.needsClarification").value(false));
    }

    // ── AC-6c : Unknown article → needsClarification ──

    @Test
    @DisplayName("AC-6c: Article inconnu → needsClarification=true avec message")
    void unknownArticleReturnsNeedsClarification() throws Exception {
        NlpExtractionRequest req = buildRequest("Bonjour comment ça va ?");

        NlpExtractionData data = NlpExtractionData.builder()
                .conversationId(CONVERSATION_ID)
                .intent("unknown")
                .detectedLanguage("fr")
                .confidence(0.25)
                .extractedWords(Map.of())
                .needsClarification(true)
                .clarificationMessage("Désolé, je n'ai pas bien compris. Tu peux me dire quel article t'intéresse et en quelle quantité ?")
                .build();

        when(nlpExtractionService.extractIntent(any())).thenReturn(data);

        mockMvc.perform(post("/api/v1/nlp/extract")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.needsClarification").value(true))
                .andExpect(jsonPath("$.data.clarificationMessage").isNotEmpty())
                .andExpect(jsonPath("$.data.articleId").isEmpty());
    }

    // ── AC-6d : Negotiation intent ──

    @Test
    @DisplayName("AC-6d: Message de négociation → intent=negotiation")
    void negotiationIntentDetected() throws Exception {
        NlpExtractionRequest req = buildRequest("C'est trop cher, baisse le prix");

        NlpExtractionData data = NlpExtractionData.builder()
                .conversationId(CONVERSATION_ID)
                .intent("negotiation")
                .detectedLanguage("fr")
                .clientSegment("street")
                .confidence(0.88)
                .extractedWords(Map.of())
                .needsClarification(false)
                .build();

        when(nlpExtractionService.extractIntent(any())).thenReturn(data);

        mockMvc.perform(post("/api/v1/nlp/extract")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("negotiation"));
    }

    // ── AC-6e : Camfranglais detection ──

    @Test
    @DisplayName("AC-6e: Message Camfranglais → detectedLanguage=cm")
    void camfranglaisMessageClassified() throws Exception {
        NlpExtractionRequest req = buildRequest("Boss la tomate la c'est how much?");

        NlpExtractionData data = NlpExtractionData.builder()
                .conversationId(CONVERSATION_ID)
                .intent("inquiry")
                .detectedLanguage("cm")
                .clientSegment("street")
                .confidence(0.85)
                .extractedWords(Map.of())
                .needsClarification(false)
                .build();

        when(nlpExtractionService.extractIntent(any())).thenReturn(data);

        mockMvc.perform(post("/api/v1/nlp/extract")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.detectedLanguage").value("cm"));
    }

    // ── AC-6h : Missing message → 400 ──

    @Test
    @DisplayName("AC-6h: Message manquant → 400 validation error")
    void missingMessageReturns400() throws Exception {
        NlpExtractionRequest req = NlpExtractionRequest.builder()
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .conversationId(CONVERSATION_ID)
                .build(); // message manquant

        mockMvc.perform(post("/api/v1/nlp/extract")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isBadRequest());
    }

    // ── AC-6i : Conversation not found → 404 ──

    @Test
    @DisplayName("AC-6i: Conversation inexistante → 404")
    void conversationNotFoundReturns404() throws Exception {
        NlpExtractionRequest req = buildRequest("Bonjour");

        when(nlpExtractionService.extractIntent(any()))
                .thenThrow(new ConversationNotFoundException(999L));

        mockMvc.perform(post("/api/v1/nlp/extract")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("CONVERSATION_NOT_FOUND"));
    }

    // ── Helper ──

    private NlpExtractionRequest buildRequest(String message) {
        return NlpExtractionRequest.builder()
                .message(message)
                .clientId(CLIENT_ID)
                .vendorId(VENDOR_ID)
                .conversationId(CONVERSATION_ID)
                .build();
    }
}
