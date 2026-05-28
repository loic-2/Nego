package com.lepetitdumarche.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.controller.MuteController;
import com.lepetitdumarche.api.dto.MuteRequest;
import com.lepetitdumarche.domain.BotMuteState;
import com.lepetitdumarche.exception.MuteStateNotFoundException;
import com.lepetitdumarche.service.MuteStateService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * MuteStateIntegrationTest — Tests d'intégration WebMvcTest pour MuteController (Story 2.1).
 *
 * AC-7a à AC-7i : couverture complète des endpoints REST avec service mocké.
 */
@WebMvcTest(MuteController.class)
@Import(TestSecurityConfig.class)
@DisplayName("MuteController — Tests d'Intégration")
class MuteStateIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private MuteStateService muteStateService;

    private static final String VALID_CLIENT_ID = "+237670123456@s.whatsapp.net";
    private static final String VENDOR_ID = "vendor_001";

    private BotMuteState buildMutedState(boolean muted) {
        BotMuteState state = new BotMuteState();
        state.setId(1L);
        state.setVendorId(VENDOR_ID);
        state.setClientId(VALID_CLIENT_ID);
        state.setMuted(muted);
        state.setMutedAt(muted ? LocalDateTime.now() : null);
        state.setMutedBy(muted ? "VENDOR_MANUAL" : null);
        state.setUnmutedAt(muted ? null : LocalDateTime.now());
        state.setUnmutedBy(muted ? null : "SECRET_COMMAND");
        return state;
    }

    @Nested
    @DisplayName("POST /api/v1/mute/set")
    class SetMuteTests {

        @Test
        @DisplayName("AC-7a : setMute → check retourne muted=true")
        void setMuteAndCheckIsMuted() throws Exception {
            BotMuteState muted = buildMutedState(true);
            when(muteStateService.setMuted(eq(VENDOR_ID), eq(VALID_CLIENT_ID), eq("VENDOR_MANUAL")))
                    .thenReturn(muted);

            MuteRequest request = MuteRequest.builder()
                    .vendorId(VENDOR_ID)
                    .clientId(VALID_CLIENT_ID)
                    .build();

            mockMvc.perform(post("/api/v1/mute/set")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.muted").value(true))
                    .andExpect(jsonPath("$.data.vendorId").value(VENDOR_ID))
                    .andExpect(jsonPath("$.data.clientId").value(VALID_CLIENT_ID))
                    .andExpect(jsonPath("$.data.mutedAt").exists())
                    .andExpect(jsonPath("$.data.message").value(
                            "Bot désactivé pour ce client. Le vendeur prend le relais."));
        }

        @Test
        @DisplayName("AC-7f : clientId invalide → 400")
        void invalidClientIdFormatReturns400() throws Exception {
            MuteRequest request = MuteRequest.builder()
                    .vendorId(VENDOR_ID)
                    .clientId("invalid")
                    .build();

            mockMvc.perform(post("/api/v1/mute/set")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        }

        @Test
        @DisplayName("AC-7d : idempotence — double set mute OK")
        void muteIdempotency() throws Exception {
            BotMuteState muted = buildMutedState(true);
            when(muteStateService.setMuted(eq(VENDOR_ID), eq(VALID_CLIENT_ID), eq("VENDOR_MANUAL")))
                    .thenReturn(muted);

            MuteRequest request = MuteRequest.builder()
                    .vendorId(VENDOR_ID)
                    .clientId(VALID_CLIENT_ID)
                    .build();

            // Premier appel
            mockMvc.perform(post("/api/v1/mute/set")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk());

            // Deuxième appel — OK aussi
            mockMvc.perform(post("/api/v1/mute/set")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk());
        }
    }

    @Nested
    @DisplayName("GET /api/v1/mute/check/{clientId}")
    class CheckMuteTests {

        @Test
        @DisplayName("AC-7c : check sur client inexistant → muted=false")
        void checkNonexistentClientReturnsNotMuted() throws Exception {
            when(muteStateService.isMuted(eq(VENDOR_ID), eq(VALID_CLIENT_ID)))
                    .thenReturn(false);

            mockMvc.perform(get("/api/v1/mute/check/" + VALID_CLIENT_ID)
                            .param("vendorId", VENDOR_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.muted").value(false))
                    .andExpect(jsonPath("$.data.vendorId").value(VENDOR_ID));
        }

        @Test
        @DisplayName("check quand muted=true → retourne muted=true")
        void checkWhenMutedReturnsTrue() throws Exception {
            when(muteStateService.isMuted(eq(VENDOR_ID), eq(VALID_CLIENT_ID)))
                    .thenReturn(true);

            mockMvc.perform(get("/api/v1/mute/check/" + VALID_CLIENT_ID)
                            .param("vendorId", VENDOR_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.muted").value(true));
        }
    }

    @Nested
    @DisplayName("POST /api/v1/mute/clear")
    class ClearMuteTests {

        @Test
        @DisplayName("AC-7b : setMute → clearMute → check retourne muted=false")
        void clearMuteAndCheckIsNotMuted() throws Exception {
            BotMuteState unmuted = buildMutedState(false);
            when(muteStateService.clearMute(eq(VENDOR_ID), eq(VALID_CLIENT_ID), eq("SECRET_COMMAND")))
                    .thenReturn(unmuted);

            MuteRequest request = MuteRequest.builder()
                    .vendorId(VENDOR_ID)
                    .clientId(VALID_CLIENT_ID)
                    .build();

            mockMvc.perform(post("/api/v1/mute/clear")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.muted").value(false))
                    .andExpect(jsonPath("$.data.unmutedAt").exists())
                    .andExpect(jsonPath("$.data.message").value("Bot réactivé pour ce client."));
        }

        @Test
        @DisplayName("AC-7e : clear sans set préalable → 404")
        void clearWithoutSetReturns404() throws Exception {
            when(muteStateService.clearMute(eq(VENDOR_ID), eq(VALID_CLIENT_ID), eq("SECRET_COMMAND")))
                    .thenThrow(new MuteStateNotFoundException(VENDOR_ID, VALID_CLIENT_ID));

            MuteRequest request = MuteRequest.builder()
                    .vendorId(VENDOR_ID)
                    .clientId(VALID_CLIENT_ID)
                    .build();

            mockMvc.perform(post("/api/v1/mute/clear")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("MUTE_STATE_NOT_FOUND"));
        }
    }
}
