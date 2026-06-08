package com.lepetitdumarche.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.controller.AdminSessionController;
import com.lepetitdumarche.api.dto.AdminSessionRequest;
import com.lepetitdumarche.api.dto.AdminSessionResponse;
import com.lepetitdumarche.service.AdminSessionService;
import com.lepetitdumarche.service.AdminSessionService.AdminCommandResult;
import com.lepetitdumarche.service.AdminSessionService.SessionStatusResult;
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
 * AdminSessionControllerTest — Tests d'intégration WebMvcTest pour AdminSessionController (Story 3.2).
 *
 * AC-6, AC-7 : couverture des endpoints REST avec service mocké.
 */
@WebMvcTest(AdminSessionController.class)
@Import(TestSecurityConfig.class)
@DisplayName("AdminSessionController — Tests d'Intégration")
class AdminSessionControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private AdminSessionService adminSessionService;

    private static final String VENDOR_ID = "vendor_001";
    private static final String ADMIN_PHONE = "+237612345678";

    @Nested
    @DisplayName("POST /api/v1/admin/session/process")
    class ProcessCommandTests {

        @Test
        @DisplayName("AC-6a : POST /process → création session, réponse avec menu principal")
        void processCommandCreatesSessionAndReturnsMenu() throws Exception {
            AdminCommandResult result = new AdminCommandResult(
                    "test-session-id", "MAIN_MENU",
                    "🛒 *Menu Admin Le Petit du Marché*\n\n1️⃣ Enregistrer un article\n...",
                    false
            );
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("menu")))
                    .thenReturn(result);

            AdminSessionRequest request = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID)
                    .vendorPhone(ADMIN_PHONE)
                    .messageText("menu")
                    .build();

            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sessionId").value("test-session-id"))
                    .andExpect(jsonPath("$.currentState").value("MAIN_MENU"))
                    .andExpect(jsonPath("$.sessionExpired").value(false))
                    .andExpect(jsonPath("$.responseMessage").isNotEmpty());
        }

        @Test
        @DisplayName("AC-6b : POST /process → session existante, progression dans le flow")
        void processCommandProgressesInFlow() throws Exception {
            AdminCommandResult result = new AdminCommandResult(
                    "test-session-id", "MANAGE_CLIENTS_MENU",
                    "👥 *Gestion clients*\n...",
                    false
            );
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("3")))
                    .thenReturn(result);

            AdminSessionRequest request = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID)
                    .vendorPhone(ADMIN_PHONE)
                    .messageText("3")
                    .build();

            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("MANAGE_CLIENTS_MENU"))
                    .andExpect(jsonPath("$.sessionExpired").value(false));
        }

        @Test
        @DisplayName("AC-6c : POST /process → session expirée → 410 GONE")
        void processCommandExpiredSessionReturns410() throws Exception {
            AdminCommandResult result = new AdminCommandResult(
                    "test-session-id", "SESSION_EXPIRED",
                    "⏰ Session expirée. Envoyez un nouveau message pour recommencer.",
                    true
            );
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("1")))
                    .thenReturn(result);

            AdminSessionRequest request = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID)
                    .vendorPhone(ADMIN_PHONE)
                    .messageText("1")
                    .build();

            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isGone())
                    .andExpect(jsonPath("$.sessionExpired").value(true))
                    .andExpect(jsonPath("$.responseMessage").value("⏰ Session expirée. Envoyez un nouveau message pour recommencer."));
        }
    }

    @Nested
    @DisplayName("GET /api/v1/admin/session/{vendorId}")
    class GetSessionStatusTests {

        @Test
        @DisplayName("AC-7a : GET /{vendorId} → session active, retourne statut complet")
        void getSessionStatusActive() throws Exception {
            LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(5);
            SessionStatusResult result = new SessionStatusResult(
                    "test-session-id", "MAIN_MENU", expiresAt, true
            );
            when(adminSessionService.getCurrentSession(VENDOR_ID)).thenReturn(result);

            mockMvc.perform(get("/api/v1/admin/session/" + VENDOR_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sessionId").value("test-session-id"))
                    .andExpect(jsonPath("$.currentState").value("MAIN_MENU"))
                    .andExpect(jsonPath("$.hasActiveSession").value(true))
                    .andExpect(jsonPath("$.expiresAt").isNotEmpty());
        }

        @Test
        @DisplayName("AC-7b : GET /{vendorId} → pas de session → hasActiveSession=false")
        void getSessionStatusNoSession() throws Exception {
            when(adminSessionService.getCurrentSession(VENDOR_ID))
                    .thenReturn(SessionStatusResult.noSession());

            mockMvc.perform(get("/api/v1/admin/session/" + VENDOR_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.hasActiveSession").value(false))
                    .andExpect(jsonPath("$.sessionId").isEmpty());
        }
    }

    @Nested
    @DisplayName("AC-8: Flow Enregistrer article — Intégration (Story 3.3)")
    class AddArticleFlowIntegrationTests {

        @Test
        @DisplayName("AC-8b : POST /process — Annulation mid-flow via '0'")
        void cancelMidFlow() throws Exception {
            AdminCommandResult cancelResult = new AdminCommandResult("sid", "MAIN_MENU",
                    "❌ Enregistrement annulé.\n\n↩️ Retour au menu principal.", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("0")))
                    .thenReturn(cancelResult);

            AdminSessionRequest request = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID).vendorPhone(ADMIN_PHONE).messageText("0").build();

            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("MAIN_MENU"))
                    .andExpect(jsonPath("$.responseMessage").value(org.hamcrest.Matchers.containsString("Enregistrement annulé")));
        }

        @Test
        @DisplayName("AC-8e : GET /{vendorId} — Session active en ADD_ARTICLE_STEP_2")
        void getSessionStatusAddArticleStep2() throws Exception {
            LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(8);
            SessionStatusResult result = new SessionStatusResult(
                    "test-sid", "ADD_ARTICLE_STEP_2", expiresAt, true
            );
            when(adminSessionService.getCurrentSession(VENDOR_ID)).thenReturn(result);

            mockMvc.perform(get("/api/v1/admin/session/" + VENDOR_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("ADD_ARTICLE_STEP_2"))
                    .andExpect(jsonPath("$.hasActiveSession").value(true));
        }
    }

    @Nested
    @DisplayName("AC-9: Flow 3 — Gérer les clients — Intégration (Story 3.5)")
    class ManageClientsFlowIntegrationTests {

        @Test
        @DisplayName("AC-9a : POST /process — Flow complet mute client")
        void fullMuteFlow() throws Exception {
            // Étape 1: MANAGE_CLIENTS_MENU → "1" → MUTE_CLIENT_ENTER_NUMBER
            AdminCommandResult step1 = new AdminCommandResult("sid", "MUTE_CLIENT_ENTER_NUMBER",
                    "📱 Entrez le numéro du client à muter (format +237...):", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("1")))
                    .thenReturn(step1);

            AdminSessionRequest req1 = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID).vendorPhone(ADMIN_PHONE).messageText("1").build();
            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req1)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("MUTE_CLIENT_ENTER_NUMBER"));

            // Étape 2: MUTE_CLIENT_ENTER_NUMBER → numéro → MUTE_CLIENT_CONFIRM
            AdminCommandResult step2 = new AdminCommandResult("sid", "MUTE_CLIENT_CONFIRM",
                    "🔇 Confirmer mise en sourdine de +237698****5432 ?\n\n1️⃣ Oui\n0️⃣ Annuler", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("+237698765432")))
                    .thenReturn(step2);

            AdminSessionRequest req2 = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID).vendorPhone(ADMIN_PHONE).messageText("+237698765432").build();
            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req2)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("MUTE_CLIENT_CONFIRM"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("Confirmer mise en sourdine")));

            // Étape 3: MUTE_CLIENT_CONFIRM → "1" → MAIN_MENU
            AdminCommandResult step3 = new AdminCommandResult("sid", "MAIN_MENU",
                    "✅ Client +237698****5432 mis en sourdine.\n\n🛒 *Menu Admin*", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("1")))
                    .thenReturn(step3);

            AdminSessionRequest req3 = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID).vendorPhone(ADMIN_PHONE).messageText("1").build();
            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req3)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("MAIN_MENU"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("mis en sourdine")));
        }

        @Test
        @DisplayName("AC-9b : POST /process — Flow complet blocage client")
        void fullBlockFlow() throws Exception {
            // Étape 1: MANAGE_CLIENTS_MENU → "2" → BLOCK_CLIENT_ENTER_NUMBER
            AdminCommandResult step1 = new AdminCommandResult("sid", "BLOCK_CLIENT_ENTER_NUMBER",
                    "🚫 Entrez le numéro à bloquer (NoRespond, +237...):", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("2")))
                    .thenReturn(step1);

            AdminSessionRequest req1 = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID).vendorPhone(ADMIN_PHONE).messageText("2").build();
            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req1)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("BLOCK_CLIENT_ENTER_NUMBER"));

            // Étape 2: BLOCK_CLIENT_ENTER_NUMBER → numéro → BLOCK_CLIENT_CONFIRM
            AdminCommandResult step2 = new AdminCommandResult("sid", "BLOCK_CLIENT_CONFIRM",
                    "⛔ Bloquer définitivement +237698****5432 ? Le bot ignorera tous ses messages.\n\n1️⃣ Confirmer\n0️⃣ Annuler", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("+237698765432")))
                    .thenReturn(step2);

            AdminSessionRequest req2 = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID).vendorPhone(ADMIN_PHONE).messageText("+237698765432").build();
            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req2)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("BLOCK_CLIENT_CONFIRM"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("Bloquer définitivement")));

            // Étape 3: BLOCK_CLIENT_CONFIRM → "1" → MAIN_MENU
            AdminCommandResult step3 = new AdminCommandResult("sid", "MAIN_MENU",
                    "✅ +237698****5432 bloqué définitivement. Le bot ignorera tous ses messages.\n\n🛒 *Menu Admin*", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("1")))
                    .thenReturn(step3);

            AdminSessionRequest req3 = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID).vendorPhone(ADMIN_PHONE).messageText("1").build();
            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req3)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("MAIN_MENU"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("bloqué définitivement")));
        }

        @Test
        @DisplayName("AC-9c : POST /process — Flow complet déblocage client")
        void fullUnblockFlow() throws Exception {
            // Étape 1: MANAGE_CLIENTS_MENU → "3" → UNBLOCK_CLIENT_ENTER_NUMBER
            AdminCommandResult step1 = new AdminCommandResult("sid", "UNBLOCK_CLIENT_ENTER_NUMBER",
                    "🔓 Entrez le numéro à débloquer (+237...):", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("3")))
                    .thenReturn(step1);

            AdminSessionRequest req1 = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID).vendorPhone(ADMIN_PHONE).messageText("3").build();
            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req1)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("UNBLOCK_CLIENT_ENTER_NUMBER"));

            // Étape 2: UNBLOCK_CLIENT_ENTER_NUMBER → numéro → MAIN_MENU (unblock direct)
            AdminCommandResult step2 = new AdminCommandResult("sid", "MAIN_MENU",
                    "✅ +237698****5432 débloqué. Le bot répondra à nouveau.\n\n🛒 *Menu Admin*", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("+237698765432")))
                    .thenReturn(step2);

            AdminSessionRequest req2 = AdminSessionRequest.builder()
                    .vendorId(VENDOR_ID).vendorPhone(ADMIN_PHONE).messageText("+237698765432").build();
            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req2)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("MAIN_MENU"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("débloqué")));
        }

        @Test
        @DisplayName("AC-9d : GET /{vendorId} — Session active en MANAGE_CLIENTS_MENU")
        void getSessionStatusManageClientsMenu() throws Exception {
            LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(7);
            SessionStatusResult result = new SessionStatusResult(
                    "test-sid", "MANAGE_CLIENTS_MENU", expiresAt, true
            );
            when(adminSessionService.getCurrentSession(VENDOR_ID)).thenReturn(result);

            mockMvc.perform(get("/api/v1/admin/session/" + VENDOR_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("MANAGE_CLIENTS_MENU"))
                    .andExpect(jsonPath("$.hasActiveSession").value(true));
        }
    }

    @Nested
    @DisplayName("AC-13: Flow 4 — Configurer rapports (Story 3.6)")
    class ConfigReportsFlowIntegrationTests {

        @Test
        @DisplayName("AC-13a : POST /process → navigation vers CONFIG_REPORTS_MENU")
        void navigateToConfigReportsMenu() throws Exception {
            AdminCommandResult result = new AdminCommandResult(
                    "sid", "CONFIG_REPORTS_MENU",
                    "📊 *Configuration des rapports*", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("4")))
                    .thenReturn(result);

            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    AdminSessionRequest.builder().vendorId(VENDOR_ID)
                                            .vendorPhone(ADMIN_PHONE).messageText("4").build())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("CONFIG_REPORTS_MENU"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("Configuration")));
        }

        @Test
        @DisplayName("AC-13b : POST /process → config heure rapport journalier")
        void configDailyReportTime() throws Exception {
            AdminCommandResult result = new AdminCommandResult(
                    "sid", "CONFIG_REPORTS_MENU",
                    "✅ Rapport journalier programmé à 07:30", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("07:30")))
                    .thenReturn(result);

            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    AdminSessionRequest.builder().vendorId(VENDOR_ID)
                                            .vendorPhone(ADMIN_PHONE).messageText("07:30").build())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("CONFIG_REPORTS_MENU"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("07:30")));
        }

        @Test
        @DisplayName("AC-13c : POST /process — config destinataire rapport")
        void configReportRecipient() throws Exception {
            AdminCommandResult result = new AdminCommandResult(
                    "sid", "CONFIG_REPORTS_MENU",
                    "✅ Rapports envoyés à ***5678", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("+237698765432")))
                    .thenReturn(result);

            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    AdminSessionRequest.builder().vendorId(VENDOR_ID)
                                            .vendorPhone(ADMIN_PHONE).messageText("+237698765432").build())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("CONFIG_REPORTS_MENU"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("envoyés")));
        }

        @Test
        @DisplayName("AC-13d : GET /{vendorId} — Session active en CONFIG_REPORTS_MENU")
        void getSessionStatusConfigReportsMenu() throws Exception {
            LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(8);
            SessionStatusResult result = new SessionStatusResult(
                    "test-sid", "CONFIG_REPORTS_MENU", expiresAt, true
            );
            when(adminSessionService.getCurrentSession(VENDOR_ID)).thenReturn(result);

            mockMvc.perform(get("/api/v1/admin/session/" + VENDOR_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("CONFIG_REPORTS_MENU"))
                    .andExpect(jsonPath("$.hasActiveSession").value(true));
        }
    }

    @Nested
    @DisplayName("AC-14: Flow 5 — Paramètres bot (Story 3.6)")
    class BotSettingsFlowIntegrationTests {

        @Test
        @DisplayName("AC-14a : POST /process — navigation BOT_SETTINGS_MENU → WARMTH_STREET")
        void navigateToWarmthStreet() throws Exception {
            AdminCommandResult result = new AdminCommandResult(
                    "sid", "PERSONA_CONFIG_WARMTH_STREET",
                    "🌶️ Niveau chaleur Marché (1=froid, 5=très chaleureux)", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("warmth_street")))
                    .thenReturn(result);

            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    AdminSessionRequest.builder().vendorId(VENDOR_ID)
                                            .vendorPhone(ADMIN_PHONE).messageText("warmth_street").build())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("PERSONA_CONFIG_WARMTH_STREET"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("Niveau chaleur")));
        }

        @Test
        @DisplayName("AC-14b : POST /process — oversell toggle hub informatif")
        void oversellToggleFlow() throws Exception {
            AdminCommandResult result = new AdminCommandResult(
                    "sid", "OVERSELL_GLOBAL_TOGGLE",
                    "ℹ️ La configuration oversell se fait article par article", false);
            when(adminSessionService.processCommand(eq(VENDOR_ID), eq(ADMIN_PHONE), eq("oversell_toggle")))
                    .thenReturn(result);

            mockMvc.perform(post("/api/v1/admin/session/process")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    AdminSessionRequest.builder().vendorId(VENDOR_ID)
                                            .vendorPhone(ADMIN_PHONE).messageText("oversell_toggle").build())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentState").value("OVERSELL_GLOBAL_TOGGLE"))
                    .andExpect(jsonPath("$.responseMessage").value(
                            org.hamcrest.Matchers.containsString("article par article")));
        }
    }
}
