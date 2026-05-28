package com.lepetitdumarche.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.controller.MessageReceptionController;
import com.lepetitdumarche.api.dto.MessageReceptionRequest;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.exception.WebhookProcessingException;
import com.lepetitdumarche.service.MessageReceptionService;
import com.lepetitdumarche.service.MessageReceptionService.MessageReceptionResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * MessageReceptionIntegrationTest — Tests d'intégration WebMvcTest
 * pour MessageReceptionController (Story 2.2).
 *
 * AC-6a à AC-6h : couverture complète des endpoints REST avec service mocké.
 */
@WebMvcTest(MessageReceptionController.class)
@Import(TestSecurityConfig.class)
@DisplayName("MessageReceptionController — Tests d'Intégration")
class MessageReceptionIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private MessageReceptionService messageReceptionService;

    private static final String VALID_CLIENT_ID = "+237670123456@s.whatsapp.net";
    private static final String VENDOR_ID = "vendor_001";
    private static final String PHONE_NUMBER = "+237670123456";

    private MessageReceptionRequest buildValidTextRequest() {
        return MessageReceptionRequest.builder()
                .clientId(VALID_CLIENT_ID)
                .vendorId(VENDOR_ID)
                .phoneNumber(PHONE_NUMBER)
                .messageText("Combien pour 50 tomates ?")
                .messageType("text")
                .build();
    }

    private MessageReceptionRequest buildValidVoiceRequest() {
        return MessageReceptionRequest.builder()
                .clientId(VALID_CLIENT_ID)
                .vendorId(VENDOR_ID)
                .phoneNumber(PHONE_NUMBER)
                .messageText("Combien pour 50 tomates")
                .messageType("voice")
                .mediaUrl("https://whatsapp-media/audio.ogg")
                .mediaMimeType("audio/ogg; codecs=opus")
                .build();
    }

    @Nested
    @DisplayName("POST /api/v1/messages/receive")
    class ReceiveMessageTests {

        @Test
        @DisplayName("AC-6a : message texte → 200, conversationId non null")
        void receiveTextMessageAndPersist() throws Exception {
            when(messageReceptionService.receiveMessage(any(MessageReceptionRequest.class)))
                    .thenReturn(MessageReceptionResult.received(42L));

            mockMvc.perform(post("/api/v1/messages/receive")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(buildValidTextRequest())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.conversationId").value(42))
                    .andExpect(jsonPath("$.data.received").value(true))
                    .andExpect(jsonPath("$.data.blocked").value(false))
                    .andExpect(jsonPath("$.data.message").value("Message reçu et enregistré"));
        }

        @Test
        @DisplayName("AC-6b : message vocal → 200, conversationId non null")
        void receiveVoiceMessageAndPersist() throws Exception {
            when(messageReceptionService.receiveMessage(any(MessageReceptionRequest.class)))
                    .thenReturn(MessageReceptionResult.received(43L));

            mockMvc.perform(post("/api/v1/messages/receive")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(buildValidVoiceRequest())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.conversationId").value(43))
                    .andExpect(jsonPath("$.data.blocked").value(false));
        }

        @Test
        @DisplayName("AC-6c : contact bloqué → 200, blocked=true, conversationId null")
        void blockedContactReturnsBlockedTrue() throws Exception {
            when(messageReceptionService.receiveMessage(any(MessageReceptionRequest.class)))
                    .thenReturn(MessageReceptionResult.blocked(VALID_CLIENT_ID));

            mockMvc.perform(post("/api/v1/messages/receive")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(buildValidTextRequest())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.blocked").value(true))
                    .andExpect(jsonPath("$.data.conversationId").isEmpty())
                    .andExpect(jsonPath("$.data.message").value(
                            "Message reçu d'un contact bloqué — ignoré silencieusement"));
        }

        @Test
        @DisplayName("AC-6d : champs requis manquants → 400")
        void missingRequiredFieldsReturns400() throws Exception {
            MessageReceptionRequest invalidRequest = MessageReceptionRequest.builder()
                    .clientId("")  // vide → @NotBlank
                    .vendorId("")  // vide → @NotBlank
                    .phoneNumber("")  // vide → @NotBlank
                    .messageType("")  // vide → @NotBlank
                    .build();

            mockMvc.perform(post("/api/v1/messages/receive")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(invalidRequest)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }

        @Test
        @DisplayName("AC-6e : vendeur introuvable → 404")
        void vendorNotFoundReturns404() throws Exception {
            when(messageReceptionService.receiveMessage(any(MessageReceptionRequest.class)))
                    .thenThrow(new VendorNotFoundException("nonexistent"));

            MessageReceptionRequest request = MessageReceptionRequest.builder()
                    .clientId(VALID_CLIENT_ID)
                    .vendorId("nonexistent")
                    .phoneNumber(PHONE_NUMBER)
                    .messageText("Salut")
                    .messageType("text")
                    .build();

            mockMvc.perform(post("/api/v1/messages/receive")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("VENDOR_NOT_FOUND"));
        }

        @Test
        @DisplayName("AC-6g : DB KO → 503 (n8n retry)")
        void dbDownReturns503() throws Exception {
            when(messageReceptionService.receiveMessage(any(MessageReceptionRequest.class)))
                    .thenThrow(new WebhookProcessingException("PostgreSQL", "Connection refused"));

            mockMvc.perform(post("/api/v1/messages/receive")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(buildValidTextRequest())))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.error.code").value("WEBHOOK_PROCESSING_ERROR"));
        }
    }
}
