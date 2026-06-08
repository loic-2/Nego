package com.lepetitdumarche.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.domain.*;
import com.lepetitdumarche.repository.*;
import com.lepetitdumarche.service.AdminSessionService.AdminCommandResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("AdminSessionService — Machine d'états conversationnelle")
class AdminSessionServiceTest {

    @Mock private VendorAdminSessionRepository sessionRepository;
    @Mock private VendorRepository vendorRepository;
    @Mock private VendorPhoneNumberRepository vendorPhoneNumberRepository;
    @Mock private NoRespondListRepository noRespondListRepository;
    @Mock private VendorPersonaRepository vendorPersonaRepository;
    @Mock private VendorCatalogueRepository vendorCatalogueRepository;
    @Mock private VendorNotificationSettingsService vendorNotificationSettingsService;
    @Mock private MuteStateService muteStateService;
    @Mock private RedisTemplate<String, String> redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;

    private AdminSessionService service;
    private Vendor testVendor;
    private static final String VENDOR_ID = "vendor_001";
    private static final String ADMIN_PHONE = "+237612345678";

    @BeforeEach
    void setUp() {
        service = new AdminSessionService(
                sessionRepository, vendorRepository, vendorPhoneNumberRepository,
                noRespondListRepository, vendorPersonaRepository,
                vendorCatalogueRepository, vendorNotificationSettingsService,
                muteStateService, redisTemplate, new ObjectMapper()
        );

        testVendor = new Vendor();
        testVendor.setId(VENDOR_ID);
        testVendor.setBusinessName("Test Vendor");
        testVendor.setPrimaryCity("Yaoundé");
        testVendor.setStatus("ACTIVE");

        // Default stubs (lenient — not all tests use them)
        lenient().when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));
        lenient().when(redisTemplate.keys(anyString())).thenReturn(Collections.emptySet());

        // AC-1 : stub validation numéro admin primaire
        VendorPhoneNumber primaryPhone = new VendorPhoneNumber();
        primaryPhone.setVendor(testVendor);
        primaryPhone.setPhoneNumber(ADMIN_PHONE);
        primaryPhone.setIsPrimary(true);
        primaryPhone.setStatus("ACTIVE");
        lenient().when(vendorPhoneNumberRepository.findByVendorIdAndIsPrimaryTrue(VENDOR_ID))
                .thenReturn(Optional.of(primaryPhone));
    }

    // ──────────────────────────────────────────────
    // Helper: create a session
    // ──────────────────────────────────────────────

    private VendorAdminSession createSession(AdminState state) {
        VendorAdminSession session = new VendorAdminSession();
        session.setId(1L);
        session.setSessionId("test-session-id");
        session.setVendor(testVendor);
        session.setCurrentState(state.name());
        session.setSessionTimeoutMinutes(10);
        session.setExpiresAt(LocalDateTime.now().plusMinutes(9));
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());
        return session;
    }

    private VendorAdminSession createExpiredSession() {
        VendorAdminSession session = createSession(AdminState.MAIN_MENU);
        session.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        return session;
    }

    // ──────────────────────────────────────────────
    // AC-1 : Initialisation de session
    // ──────────────────────────────────────────────

    @Nested
    @DisplayName("AC-1: Initialisation de session admin")
    class SessionInitialization {

        @Test
        @DisplayName("Crée une nouvelle session avec état MAIN_MENU")
        void shouldCreateNewSessionWithMainMenu() {
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.empty());
            when(sessionRepository.findByExpiresAtBefore(any())).thenReturn(Collections.emptyList());
            when(sessionRepository.save(any(VendorAdminSession.class))).thenAnswer(inv -> {
                VendorAdminSession s = inv.getArgument(0);
                s.setId(1L);
                return s;
            });

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.sessionExpired()).isFalse();
            // Navigation MAIN_MENU → ADD_ARTICLE_STEP_1 → le message d'accueil réel s'affiche
            assertThat(result.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_1.name());
            assertThat(result.responseMessage()).contains("Nouvel article");
            verify(sessionRepository, atLeastOnce()).save(any(VendorAdminSession.class));
        }

        @Test
        @DisplayName("Réutilise une session existante non expirée")
        void shouldReuseExistingActiveSession() {
            VendorAdminSession existing = createSession(AdminState.MAIN_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(existing));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "3");

            assertThat(result.sessionExpired()).isFalse();
            assertThat(result.currentState()).isEqualTo(AdminState.MANAGE_CLIENTS_MENU.name());
            verify(sessionRepository).save(any(VendorAdminSession.class)); // extendSession + persist
        }

        @Test
        @DisplayName("Recrée une session si l'ancienne est expirée")
        void shouldCreateNewSessionWhenPreviousExpired() {
            VendorAdminSession expired = createExpiredSession();
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.empty());
            when(sessionRepository.findByExpiresAtBefore(any())).thenReturn(List.of(expired));
            when(sessionRepository.save(any(VendorAdminSession.class))).thenAnswer(inv -> {
                VendorAdminSession s = inv.getArgument(0);
                s.setId(2L);
                s.setSessionId("new-session-id");
                return s;
            });

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "5");

            assertThat(result.sessionExpired()).isFalse();
            assertThat(result.currentState()).isEqualTo(AdminState.BOT_SETTINGS_MENU.name());
            verify(sessionRepository).delete(expired);
        }
    }

    // ──────────────────────────────────────────────
    // AC-2 : Transitions et navigation
    // ──────────────────────────────────────────────

    @Nested
    @DisplayName("AC-2: Transitions de la machine d'états")
    class StateTransitions {

        @Test
        @DisplayName("MAIN_MENU + '1' → ADD_ARTICLE_STEP_1 (placeholder)")
        void mainMenuToAddArticle() {
            VendorAdminSession session = createSession(AdminState.MAIN_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_1.name());
            assertThat(result.responseMessage()).contains("Nouvel article");
        }

        @Test
        @DisplayName("MAIN_MENU + '3' → MANAGE_CLIENTS_MENU")
        void mainMenuToManageClients() {
            VendorAdminSession session = createSession(AdminState.MAIN_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "3");

            assertThat(result.currentState()).isEqualTo(AdminState.MANAGE_CLIENTS_MENU.name());
            assertThat(result.responseMessage()).contains("Gestion clients");
        }

        @Test
        @DisplayName("MAIN_MENU + '5' → BOT_SETTINGS_MENU")
        void mainMenuToBotSettings() {
            VendorAdminSession session = createSession(AdminState.MAIN_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "5");

            assertThat(result.currentState()).isEqualTo(AdminState.BOT_SETTINGS_MENU.name());
            assertThat(result.responseMessage()).contains("Paramètres du bot");
        }

        @Test
        @DisplayName("'0' à tout moment → retour MAIN_MENU")
        void cancelReturnsToMainMenu() {
            VendorAdminSession session = createSession(AdminState.MANAGE_CLIENTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("Retour au menu principal");
        }

        @Test
        @DisplayName("Timeout session → SESSION_EXPIRED")
        void expiredSessionReturnsExpiredMessage() {
            VendorAdminSession expired = createExpiredSession();
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(expired));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.sessionExpired()).isTrue();
            assertThat(result.currentState()).isEqualTo(AdminState.SESSION_EXPIRED.name());
            assertThat(result.responseMessage()).contains("Session expirée");
            verify(sessionRepository).delete(expired);
        }

        @Test
        @DisplayName("Commande invalide → message d'erreur, état inchangé")
        void invalidCommandShowsError() {
            VendorAdminSession session = createSession(AdminState.MAIN_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "7");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("Option invalide");
        }
    }

    // ──────────────────────────────────────────────
    // AC-7: Flow Enregistrer article (Story 3.3)
    // ──────────────────────────────────────────────

    @Nested
    @DisplayName("AC-7: Flow 1 — Enregistrer article")
    class AddArticleFlow {

        private VendorAdminSession createAddArticleSession(AdminState state) {
            VendorAdminSession session = createSession(state);
            if (state == AdminState.ADD_ARTICLE_STEP_2) {
                try {
                    Map<String, String> ctx = new HashMap<>();
                    ctx.put("articleId", "riz_25kg");
                    ctx.put("articleName", "Riz Parfumé 25kg");
                    session.setContextData(new ObjectMapper().writeValueAsString(ctx));
                } catch (Exception e) { /* ignore */ }
            }
            if (state == AdminState.ADD_ARTICLE_STEP_3) {
                try {
                    Map<String, String> ctx = new HashMap<>();
                    ctx.put("articleId", "riz_25kg");
                    ctx.put("articleName", "Riz Parfumé 25kg");
                    ctx.put("basePrice", "12500");
                    ctx.put("costPrice", "11000");
                    ctx.put("marginMin", "8");
                    ctx.put("marginMax", "15");
                    ctx.put("stockQuantity", "50");
                    session.setContextData(new ObjectMapper().writeValueAsString(ctx));
                } catch (Exception e) { /* ignore */ }
            }
            return session;
        }

        @Test
        @DisplayName("7.1: Flow complet nominal — sans oversell, sans volume")
        void fullFlowNominalNoOversell() {
            // Step 1: MAIN_MENU → "1"
            VendorAdminSession session = createSession(AdminState.MAIN_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorCatalogueRepository.findByVendorIdAndArticleId(eq(VENDOR_ID), eq("riz_25kg")))
                    .thenReturn(Optional.empty());

            AdminCommandResult r1 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");
            assertThat(r1.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_1.name());
            assertThat(r1.responseMessage()).contains("Nouvel article");

            // Step 2: ADD_ARTICLE_STEP_1 → entrer slug,nom
            AdminCommandResult r2 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "riz_25kg, Riz Parfumé 25kg");
            assertThat(r2.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_2.name());
            assertThat(r2.responseMessage()).contains("Étape 2/3");

            // Step 3: ADD_ARTICLE_STEP_2 → entrer prix
            AdminCommandResult r3 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "12500, 11000, 8, 15, 50");
            assertThat(r3.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_3.name());
            assertThat(r3.responseMessage()).contains("Étape 3/3");

            // Step 4: ADD_ARTICLE_STEP_3 → "2" (oversell non)
            AdminCommandResult r4 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "2");
            assertThat(r4.currentState()).isEqualTo(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS.name());
            assertThat(r4.responseMessage()).contains("remises de volume");

            // Step 5: Volume → "2" (non)
            AdminCommandResult r5 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "2");
            assertThat(r5.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_3.name());
            assertThat(r5.responseMessage()).contains("Confirmation finale");

            // Step 6: Confirmer → "1"
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));
            AdminCommandResult r6 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");
            assertThat(r6.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(r6.responseMessage()).contains("Article enregistré");
            verify(vendorCatalogueRepository).upsertNative(any(VendorCatalogue.class));
            verify(redisTemplate).keys(anyString());
        }

        @Test
        @DisplayName("7.2: Flow complet avec oversell activé")
        void fullFlowWithOversell() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_STEP_3);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            // Oversell → "1"
            AdminCommandResult r1 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");
            assertThat(r1.currentState()).isEqualTo(AdminState.ADD_ARTICLE_OVERSELL_QTY.name());
            assertThat(r1.responseMessage()).contains("Quantité maximum");

            // Entrer maxOversellQty
            AdminCommandResult r2 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "10");
            assertThat(r2.currentState()).isEqualTo(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS.name());
            assertThat(r2.responseMessage()).contains("remises de volume");

            // Volume → "2" (non)
            AdminCommandResult r3 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "2");
            assertThat(r3.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_3.name());
            assertThat(r3.responseMessage()).contains("OUI (max +10)");

            // Confirmer
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));
            AdminCommandResult r4 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");
            assertThat(r4.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(r4.responseMessage()).contains("Article enregistré");
        }

        @Test
        @DisplayName("7.3: Flow avec remises de volume configurées")
        void flowWithVolumeBreakpoints() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_STEP_3);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            // Oversell → "2" (non)
            AdminCommandResult r1 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "2");
            assertThat(r1.currentState()).isEqualTo(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS.name());

            // Volume → "1" (oui)
            AdminCommandResult r2 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");
            assertThat(r2.currentState()).isEqualTo(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS.name());
            assertThat(r2.responseMessage()).contains("Entrez les paliers");

            // Entrer les breakpoints
            AdminCommandResult r3 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "5:2, 20:5, 50:8");
            assertThat(r3.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_3.name());
            assertThat(r3.responseMessage()).contains("Confirmation finale");

            // Confirmer
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));
            AdminCommandResult r4 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");
            assertThat(r4.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(r4.responseMessage()).contains("Article enregistré");
        }

        @Test
        @DisplayName("7.4: Article en doublon — modification acceptée")
        void duplicateArticleModificationAccepted() {
            VendorAdminSession session = createSession(AdminState.MAIN_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            // Article déjà existant
            VendorCatalogue existing = new VendorCatalogue();
            existing.setArticleId("riz_25kg");
            existing.setArticleName("Riz 25kg");
            when(vendorCatalogueRepository.findByVendorIdAndArticleId(eq(VENDOR_ID), eq("riz_25kg")))
                    .thenReturn(Optional.of(existing));

            // Step 1
            service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");
            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "riz_25kg, Riz Parfumé 25kg");
            assertThat(r.currentState()).isEqualTo(AdminState.ADD_ARTICLE_DUPLICATE_CONFIRM.name());
            assertThat(r.responseMessage()).contains("existe déjà");

            // Accepter modification
            AdminCommandResult r2 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");
            assertThat(r2.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_2.name());
            assertThat(r2.responseMessage()).contains("Étape 2/3");
        }

        @Test
        @DisplayName("7.5: Article en doublon — modification refusée")
        void duplicateArticleModificationRefused() {
            VendorAdminSession session = createSession(AdminState.ADD_ARTICLE_DUPLICATE_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("articleId", "riz_25kg");
                ctx.put("articleName", "Riz Parfumé 25kg");
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");
            assertThat(r.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(r.responseMessage()).contains("Enregistrement annulé");
        }

        @Test
        @DisplayName("7.6: Validation prix invalide (basePrice < costPrice)")
        void invalidPriceValidation() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_STEP_2);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "5000, 11000, 8, 15, 50");
            assertThat(r.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_2.name());
            assertThat(r.responseMessage()).contains("prix de vente");
            assertThat(r.responseMessage()).contains("prix de revient");
        }

        @Test
        @DisplayName("7.7: Validation marge incohérente")
        void invalidMarginValidation() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_STEP_2);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "12500, 11000, 20, 10, 50");
            assertThat(r.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_2.name());
            assertThat(r.responseMessage()).contains("marge minimum");
        }

        @Test
        @DisplayName("7.8: Format step 1 invalide (pas de virgule)")
        void invalidFormatStep1() {
            VendorAdminSession session = createSession(AdminState.ADD_ARTICLE_STEP_1);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "riz_25kg");
            assertThat(r.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_1.name());
            assertThat(r.responseMessage()).contains("Format invalide");
        }

        @Test
        @DisplayName("7.9: Format step 2 invalide (valeurs non-numériques)")
        void invalidFormatStep2() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_STEP_2);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "abc, def, x, y, z");
            assertThat(r.currentState()).isEqualTo(AdminState.ADD_ARTICLE_STEP_2.name());
            assertThat(r.responseMessage()).contains("nombres valides");
        }

        @Test
        @DisplayName("7.10: Annulation '0' au milieu du flow")
        void cancelMidFlow() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_STEP_2);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");
            assertThat(r.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(r.responseMessage()).contains("Retour au menu principal");
        }

        @Test
        @DisplayName("7.11: Oversell qty invalide (négatif)")
        void invalidOversellQty() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_OVERSELL_QTY);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            // "0" = cancel global, on utilise -5 pour tester la validation
            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "-5");
            assertThat(r.currentState()).isEqualTo(AdminState.ADD_ARTICLE_OVERSELL_QTY.name());
            assertThat(r.responseMessage()).contains("> 0");
        }

        @Test
        @DisplayName("7.12: Volume breakpoints invalides (ordre non croissant)")
        void invalidVolumeBreakpointsNonIncreasing() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "50:5, 20:2");
            assertThat(r.currentState()).isEqualTo(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS.name());
            assertThat(r.responseMessage()).contains("croissant");
        }

        @Test
        @DisplayName("7.13: Volume breakpoints > 5 paliers")
        void tooManyVolumeBreakpoints() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "5:1, 10:2, 20:3, 30:4, 40:5, 50:6");
            assertThat(r.currentState()).isEqualTo(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS.name());
            assertThat(r.responseMessage()).contains("Max 5 paliers");
        }

        @Test
        @DisplayName("7.14: Persistance effective en DB")
        void persistenceCalledOnConfirm() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_STEP_3);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("articleId", "riz_25kg");
                ctx.put("articleName", "Riz Parfumé 25kg");
                ctx.put("basePrice", "12500");
                ctx.put("costPrice", "11000");
                ctx.put("marginMin", "8");
                ctx.put("marginMax", "15");
                ctx.put("stockQuantity", "50");
                ctx.put("allowOversell", "false");
                ctx.put("maxOversellQty", "0");
                ctx.put("volumeBreakpoints", "[]");
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));

            AdminCommandResult r = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");
            assertThat(r.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(r.responseMessage()).contains("Article enregistré");
            verify(vendorCatalogueRepository).upsertNative(any(VendorCatalogue.class));
        }

        @Test
        @DisplayName("7.15: Invalidation Redis après succès")
        void redisInvalidationOnSuccess() {
            VendorAdminSession session = createAddArticleSession(AdminState.ADD_ARTICLE_STEP_3);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("articleId", "riz_25kg");
                ctx.put("articleName", "Riz Parfumé 25kg");
                ctx.put("basePrice", "12500");
                ctx.put("costPrice", "11000");
                ctx.put("marginMin", "8");
                ctx.put("marginMax", "15");
                ctx.put("stockQuantity", "50");
                ctx.put("allowOversell", "false");
                ctx.put("maxOversellQty", "0");
                ctx.put("volumeBreakpoints", "[]");
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));
            when(redisTemplate.keys(contains("vendor:"))).thenReturn(Set.of("vendor:vendor_001:catalogue:key1"));

            service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            verify(redisTemplate).keys(contains("vendor:vendor_001"));
            verify(redisTemplate).delete(anySet());
        }
    }

    // ──────────────────────────────────────────────
    // AC-8: Flow 3 — Gérer les clients (Story 3.5)
    // ──────────────────────────────────────────────

    @Nested
    @DisplayName("AC-8: Flow 3 — Gérer les clients (Mute, Block, Unblock)")
    class ManageClientsFlow {

        private static final String TARGET_PHONE = "+237698765432";

        // ── Navigation ──

        @Test
        @DisplayName("8.1: MANAGE_CLIENTS_MENU → '1' → MUTE_CLIENT_ENTER_NUMBER")
        void manageClientsToMuteEnterNumber() {
            VendorAdminSession session = createSession(AdminState.MANAGE_CLIENTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.currentState()).isEqualTo(AdminState.MUTE_CLIENT_ENTER_NUMBER.name());
            assertThat(result.responseMessage()).contains("numéro du client à muter");
        }

        @Test
        @DisplayName("8.2: MANAGE_CLIENTS_MENU → '2' → BLOCK_CLIENT_ENTER_NUMBER")
        void manageClientsToBlockEnterNumber() {
            VendorAdminSession session = createSession(AdminState.MANAGE_CLIENTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "2");

            assertThat(result.currentState()).isEqualTo(AdminState.BLOCK_CLIENT_ENTER_NUMBER.name());
            assertThat(result.responseMessage()).contains("numéro à bloquer");
        }

        @Test
        @DisplayName("8.3: MANAGE_CLIENTS_MENU → '3' → UNBLOCK_CLIENT_ENTER_NUMBER")
        void manageClientsToUnblockEnterNumber() {
            VendorAdminSession session = createSession(AdminState.MANAGE_CLIENTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "3");

            assertThat(result.currentState()).isEqualTo(AdminState.UNBLOCK_CLIENT_ENTER_NUMBER.name());
            assertThat(result.responseMessage()).contains("numéro à débloquer");
        }

        @Test
        @DisplayName("8.4: MANAGE_CLIENTS_MENU — commande invalide")
        void manageClientsInvalidCommand() {
            VendorAdminSession session = createSession(AdminState.MANAGE_CLIENTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "4");

            assertThat(result.currentState()).isEqualTo(AdminState.MANAGE_CLIENTS_MENU.name());
            assertThat(result.responseMessage()).contains("Option invalide");
        }

        @Test
        @DisplayName("8.4b: MANAGE_CLIENTS_MENU — entrées boundary (5, vide, espaces)")
        void manageClientsBoundaryInputs() {
            VendorAdminSession session = createSession(AdminState.MANAGE_CLIENTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            // "5" — hors limites
            AdminCommandResult r1 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "5");
            assertThat(r1.currentState()).isEqualTo(AdminState.MANAGE_CLIENTS_MENU.name());
            assertThat(r1.responseMessage()).contains("Option invalide");

            // Chaîne vide
            AdminCommandResult r2 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "");
            assertThat(r2.currentState()).isEqualTo(AdminState.MANAGE_CLIENTS_MENU.name());
            assertThat(r2.responseMessage()).contains("Option invalide");

            // Espaces
            AdminCommandResult r3 = service.processCommand(VENDOR_ID, ADMIN_PHONE, "   ");
            assertThat(r3.currentState()).isEqualTo(AdminState.MANAGE_CLIENTS_MENU.name());
            assertThat(r3.responseMessage()).contains("Option invalide");
        }

        @Test
        @DisplayName("8.4c: Saut d'état direct — MUTE_CLIENT_CONFIRM sans passer par le menu")
        void directStateJumpMuteConfirm() {
            // Si un utilisateur saute directement à MUTE_CLIENT_CONFIRM sans contexte
            VendorAdminSession session = createSession(AdminState.MUTE_CLIENT_CONFIRM);
            // Pas de muteTargetPhone dans le context_data
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            // Doit gérer l'absence de contexte sans planter
            assertThat(result.sessionExpired()).isFalse();
            assertThat(result.responseMessage()).isNotEmpty();
        }

        // ── Mute flow ──

        @Test
        @DisplayName("8.5: MUTE_CLIENT_ENTER_NUMBER — E.164 valide → confirmation")
        void muteValidPhoneShowsConfirmation() {
            VendorAdminSession session = createSession(AdminState.MUTE_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, TARGET_PHONE);

            assertThat(result.currentState()).isEqualTo(AdminState.MUTE_CLIENT_CONFIRM.name());
            assertThat(result.responseMessage()).contains("Confirmer mise en sourdine");
            // Le numéro doit être masqué
            assertThat(result.responseMessage()).doesNotContain(TARGET_PHONE);
            assertThat(result.responseMessage()).contains("****");
        }

        @Test
        @DisplayName("8.6: MUTE_CLIENT_ENTER_NUMBER — numéro invalide → erreur")
        void muteInvalidPhoneShowsError() {
            VendorAdminSession session = createSession(AdminState.MUTE_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0612345678");

            assertThat(result.currentState()).isEqualTo(AdminState.MUTE_CLIENT_ENTER_NUMBER.name());
            assertThat(result.responseMessage()).contains("Format invalide");
        }

        @Test
        @DisplayName("8.6b: MUTE_CLIENT_ENTER_NUMBER — entrée null → erreur")
        void muteNullPhoneShowsError() {
            VendorAdminSession session = createSession(AdminState.MUTE_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, null);

            assertThat(result.currentState()).isEqualTo(AdminState.MUTE_CLIENT_ENTER_NUMBER.name());
            assertThat(result.responseMessage()).contains("Format invalide");
        }

        @Test
        @DisplayName("8.7: MUTE_CLIENT_CONFIRM → '1' → mute effectif + retour MAIN_MENU")
        void muteConfirmYes() {
            VendorAdminSession session = createSession(AdminState.MUTE_CLIENT_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("muteTargetPhone", TARGET_PHONE);
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("mis en sourdine");
            verify(muteStateService).setMuted(eq(VENDOR_ID), eq(TARGET_PHONE), eq("ADMIN"));
            verify(redisTemplate).keys(contains("vendor:vendor_001"));
        }

        @Test
        @DisplayName("8.8: MUTE_CLIENT_CONFIRM → '0' → retour MANAGE_CLIENTS_MENU")
        void muteConfirmNo() {
            VendorAdminSession session = createSession(AdminState.MUTE_CLIENT_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("muteTargetPhone", TARGET_PHONE);
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("Retour au menu principal");
            verify(muteStateService, never()).setMuted(anyString(), anyString(), anyString());
        }

        // ── Block flow ──

        @Test
        @DisplayName("8.9: BLOCK_CLIENT_ENTER_NUMBER — numéro valide → confirmation")
        void blockValidPhoneShowsConfirmation() {
            VendorAdminSession session = createSession(AdminState.BLOCK_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, TARGET_PHONE);

            assertThat(result.currentState()).isEqualTo(AdminState.BLOCK_CLIENT_CONFIRM.name());
            assertThat(result.responseMessage()).contains("Bloquer définitivement");
            assertThat(result.responseMessage()).doesNotContain(TARGET_PHONE);
        }

        @Test
        @DisplayName("8.10: BLOCK_CLIENT_CONFIRM → '1' → NoRespondList créé + Redis invalidé")
        void blockConfirmYes() {
            VendorAdminSession session = createSession(AdminState.BLOCK_CLIENT_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("blockTargetPhone", TARGET_PHONE);
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(noRespondListRepository.existsByVendorIdAndPhoneNumber(VENDOR_ID, TARGET_PHONE))
                    .thenReturn(false);
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("bloqué définitivement");
            verify(noRespondListRepository).save(any(NoRespondList.class));
            verify(redisTemplate).keys(contains("vendor:vendor_001"));
        }

        @Test
        @DisplayName("8.11: BLOCK_CLIENT_CONFIRM — numéro déjà bloqué")
        void blockAlreadyBlocked() {
            VendorAdminSession session = createSession(AdminState.BLOCK_CLIENT_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("blockTargetPhone", TARGET_PHONE);
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(noRespondListRepository.existsByVendorIdAndPhoneNumber(VENDOR_ID, TARGET_PHONE))
                    .thenReturn(true);

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("déjà bloqué");
            verify(noRespondListRepository, never()).save(any());
        }

        @Test
        @DisplayName("8.12: BLOCK_CLIENT_CONFIRM → '0' → retour MANAGE_CLIENTS_MENU")
        void blockConfirmNo() {
            VendorAdminSession session = createSession(AdminState.BLOCK_CLIENT_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("blockTargetPhone", TARGET_PHONE);
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("Retour au menu principal");
            verify(noRespondListRepository, never()).save(any());
        }

        // ── Unblock flow ──

        @Test
        @DisplayName("8.13: UNBLOCK_CLIENT_ENTER_NUMBER — numéro présent → suppression + Redis")
        void unblockExistingNumber() {
            VendorAdminSession session = createSession(AdminState.UNBLOCK_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            NoRespondList existingEntry = new NoRespondList();
            existingEntry.setId(42L);
            existingEntry.setVendor(testVendor);
            existingEntry.setPhoneNumber(TARGET_PHONE);
            existingEntry.setAddedBy("ADMIN");
            when(noRespondListRepository.findByVendorIdAndPhoneNumber(VENDOR_ID, TARGET_PHONE))
                    .thenReturn(Optional.of(existingEntry));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, TARGET_PHONE);

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("débloqué");
            verify(noRespondListRepository).delete(existingEntry);
            verify(redisTemplate).keys(contains("vendor:vendor_001"));
        }

        @Test
        @DisplayName("8.14: UNBLOCK_CLIENT_ENTER_NUMBER — numéro absent → message informatif")
        void unblockNonExistentNumber() {
            VendorAdminSession session = createSession(AdminState.UNBLOCK_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(noRespondListRepository.findByVendorIdAndPhoneNumber(VENDOR_ID, TARGET_PHONE))
                    .thenReturn(Optional.empty());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, TARGET_PHONE);

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("n'est pas dans la liste");
            verify(noRespondListRepository, never()).delete(any());
        }

        @Test
        @DisplayName("8.15: UNBLOCK_CLIENT_ENTER_NUMBER — numéro invalide → erreur")
        void unblockInvalidPhone() {
            VendorAdminSession session = createSession(AdminState.UNBLOCK_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "not-a-number");

            assertThat(result.currentState()).isEqualTo(AdminState.UNBLOCK_CLIENT_ENTER_NUMBER.name());
            assertThat(result.responseMessage()).contains("Format invalide");
        }

        // ── Redis invalidation ──

        @Test
        @DisplayName("8.16: Invalidation Redis après mute")
        void redisInvalidatedAfterMute() {
            VendorAdminSession session = createSession(AdminState.MUTE_CLIENT_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("muteTargetPhone", TARGET_PHONE);
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(redisTemplate.keys(eq("vendor:vendor_001:*"))).thenReturn(Set.of("vendor:vendor_001:catalogue:key1"));

            service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            // Vérifier pattern exact et clés supprimées
            verify(redisTemplate).keys(eq("vendor:vendor_001:*"));
            verify(redisTemplate).delete(anySet());
        }

        @Test
        @DisplayName("8.17: Invalidation Redis après block")
        void redisInvalidatedAfterBlock() {
            VendorAdminSession session = createSession(AdminState.BLOCK_CLIENT_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("blockTargetPhone", TARGET_PHONE);
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(noRespondListRepository.existsByVendorIdAndPhoneNumber(VENDOR_ID, TARGET_PHONE))
                    .thenReturn(false);
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));
            when(redisTemplate.keys(eq("vendor:vendor_001:*"))).thenReturn(Set.of("vendor:vendor_001:key1"));

            service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            verify(redisTemplate).keys(eq("vendor:vendor_001:*"));
            verify(redisTemplate).delete(anySet());
        }

        @Test
        @DisplayName("8.18: Invalidation Redis après unblock")
        void redisInvalidatedAfterUnblock() {
            VendorAdminSession session = createSession(AdminState.UNBLOCK_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            NoRespondList entry = new NoRespondList();
            entry.setId(99L);
            entry.setVendor(testVendor);
            entry.setPhoneNumber(TARGET_PHONE);
            when(noRespondListRepository.findByVendorIdAndPhoneNumber(VENDOR_ID, TARGET_PHONE))
                    .thenReturn(Optional.of(entry));
            when(redisTemplate.keys(eq("vendor:vendor_001:*"))).thenReturn(Set.of("vendor:vendor_001:key1"));

            service.processCommand(VENDOR_ID, ADMIN_PHONE, TARGET_PHONE);

            // Vérifier pattern exact et suppression effective
            verify(redisTemplate).keys(eq("vendor:vendor_001:*"));
            verify(redisTemplate).delete(anySet());
        }

        // ── Mute error handling ──

        @Test
        @DisplayName("8.19: Mute — erreur muteStateService → retour menu avec message d'erreur")
        void muteServiceError() {
            VendorAdminSession session = createSession(AdminState.MUTE_CLIENT_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("muteTargetPhone", TARGET_PHONE);
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            doThrow(new RuntimeException("Mute service down"))
                    .when(muteStateService).setMuted(eq(VENDOR_ID), eq(TARGET_PHONE), eq("ADMIN"));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.currentState()).isEqualTo(AdminState.MANAGE_CLIENTS_MENU.name());
            assertThat(result.responseMessage()).contains("Erreur lors de la mise en sourdine");
        }

        @Test
        @DisplayName("8.19b: Block — erreur DB lors du save → message d'erreur")
        void blockDbError() {
            VendorAdminSession session = createSession(AdminState.BLOCK_CLIENT_CONFIRM);
            try {
                Map<String, String> ctx = new HashMap<>();
                ctx.put("blockTargetPhone", TARGET_PHONE);
                session.setContextData(new ObjectMapper().writeValueAsString(ctx));
            } catch (Exception e) { /* ignore */ }
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(noRespondListRepository.existsByVendorIdAndPhoneNumber(VENDOR_ID, TARGET_PHONE))
                    .thenReturn(false);
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));
            doThrow(new org.springframework.dao.DataIntegrityViolationException("DB connection lost"))
                    .when(noRespondListRepository).save(any(NoRespondList.class));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            // Ne doit pas crasher — doit rediriger proprement
            assertThat(result.sessionExpired()).isFalse();
            assertThat(result.responseMessage()).isNotEmpty();
        }

        // ── "0" cancel from sub-states ──

        @Test
        @DisplayName("8.20: '0' depuis MUTE_CLIENT_ENTER_NUMBER → retour MAIN_MENU")
        void cancelFromMuteEnterNumber() {
            VendorAdminSession session = createSession(AdminState.MUTE_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("Retour au menu principal");
        }

        @Test
        @DisplayName("8.21: '0' depuis BLOCK_CLIENT_ENTER_NUMBER → retour MAIN_MENU")
        void cancelFromBlockEnterNumber() {
            VendorAdminSession session = createSession(AdminState.BLOCK_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("Retour au menu principal");
        }

        @Test
        @DisplayName("8.22: '0' depuis UNBLOCK_CLIENT_ENTER_NUMBER → retour MAIN_MENU")
        void cancelFromUnblockEnterNumber() {
            VendorAdminSession session = createSession(AdminState.UNBLOCK_CLIENT_ENTER_NUMBER);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");

            assertThat(result.currentState()).isEqualTo(AdminState.MAIN_MENU.name());
            assertThat(result.responseMessage()).contains("Retour au menu principal");
        }
    }

    // ──────────────────────────────────────────────
    // AC-11: Flow 4 — Configurer rapports (Story 3.6)
    // ──────────────────────────────────────────────

    @Nested
    @DisplayName("AC-11: Flow 4 — Configurer rapports")
    class ConfigReportsFlow {

        private VendorNotificationSettings createSettings() {
            VendorNotificationSettings s = new VendorNotificationSettings();
            s.setId(1L);
            s.setVendor(testVendor);
            s.setDailyReportEnabled(false);
            s.setDailyReportTime("07:00");
            s.setWeeklyReportEnabled(false);
            s.setWeeklyReportDay("FRIDAY");
            s.setWeeklyReportTime("19:00");
            s.setReportRecipientNumber(null);
            return s;
        }

        @Test
        @DisplayName("11.1: MAIN_MENU + '4' → CONFIG_REPORTS_MENU")
        void mainMenuToConfigReports() {
            VendorAdminSession session = createSession(AdminState.MAIN_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "4");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
            assertThat(result.responseMessage()).contains("Configuration des rapports");
        }

        @Test
        @DisplayName("11.2: CONFIG_REPORTS_MENU + '1' → CONFIG_REPORT_TIME")
        void configReportsToDailyReport() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_TIME.name());
            assertThat(result.responseMessage()).contains("Rapport journalier");
            assertThat(result.responseMessage()).contains("07:00");
        }

        @Test
        @DisplayName("11.3: CONFIG_REPORT_TIME — toggle activer")
        void dailyReportToggleEnable() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_TIME);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            settings.setDailyReportEnabled(false);
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(settings.getDailyReportEnabled()).isTrue();
            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
            assertThat(result.responseMessage()).contains("activé");
        }

        @Test
        @DisplayName("11.4: CONFIG_REPORT_TIME — toggle désactiver")
        void dailyReportToggleDisable() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_TIME);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            settings.setDailyReportEnabled(true);
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(settings.getDailyReportEnabled()).isFalse();
            assertThat(result.responseMessage()).contains("désactivé");
        }

        @Test
        @DisplayName("11.5: CONFIG_REPORT_TIME + '2' → mode awaiting_time_input")
        void dailyReportEnterTimeMode() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_TIME);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "2");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_TIME.name());
            assertThat(result.responseMessage()).contains("HH:MM");
        }

        @Test
        @DisplayName("11.6: CONFIG_REPORT_TIME — saisie heure valide '07:30'")
        void dailyReportValidTimeInput() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_TIME);
            // Set awaiting_time_input flag
            try {
                session.setContextData("{\"awaiting_time_input\":\"true\"}");
            } catch (Exception ignored) {}
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "07:30");

            assertThat(settings.getDailyReportTime()).isEqualTo("07:30");
            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
            assertThat(result.responseMessage()).contains("07:30");
        }

        @Test
        @DisplayName("11.7: CONFIG_REPORT_TIME — saisie heure invalide '25:00'")
        void dailyReportInvalidHour() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_TIME);
            try {
                session.setContextData("{\"awaiting_time_input\":\"true\"}");
            } catch (Exception ignored) {}
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "25:00");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_TIME.name());
            assertThat(result.responseMessage()).contains("Format invalide");
        }

        @Test
        @DisplayName("11.8: CONFIG_REPORT_TIME — saisie format invalide '7h30'")
        void dailyReportInvalidFormat() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_TIME);
            try {
                session.setContextData("{\"awaiting_time_input\":\"true\"}");
            } catch (Exception ignored) {}
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "7h30");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_TIME.name());
            assertThat(result.responseMessage()).contains("Format invalide");
        }

        @Test
        @DisplayName("11.9: CONFIG_REPORTS_MENU + '2' → CONFIG_REPORT_DAY")
        void configReportsToWeeklyReport() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "2");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_DAY.name());
            assertThat(result.responseMessage()).contains("Rapport hebdomadaire");
        }

        @Test
        @DisplayName("11.10: CONFIG_REPORT_DAY — toggle activer")
        void weeklyReportToggleEnable() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_DAY);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            settings.setWeeklyReportEnabled(false);
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(settings.getWeeklyReportEnabled()).isTrue();
            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
        }

        @Test
        @DisplayName("11.11: CONFIG_REPORT_DAY + '2' → mode awaiting_weekly_day_input")
        void weeklyReportEnterDayMode() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_DAY);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "2");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_DAY.name());
            assertThat(result.responseMessage()).contains("Choisissez le jour");
        }

        @Test
        @DisplayName("11.12: CONFIG_REPORT_DAY — saisie jour '5' (Vendredi)")
        void weeklyReportChooseFriday() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_DAY);
            try {
                session.setContextData("{\"awaiting_weekly_day_input\":\"true\"}");
            } catch (Exception ignored) {}
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            settings.setWeeklyReportDay("MONDAY");
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "5");

            assertThat(settings.getWeeklyReportDay()).isEqualTo("FRIDAY");
            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
            assertThat(result.responseMessage()).contains("Vendredi");
        }

        @Test
        @DisplayName("11.13: CONFIG_REPORT_DAY — saisie jour invalide '8'")
        void weeklyReportInvalidDay() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_DAY);
            try {
                session.setContextData("{\"awaiting_weekly_day_input\":\"true\"}");
            } catch (Exception ignored) {}
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "8");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_DAY.name());
            assertThat(result.responseMessage()).contains("Option invalide");
        }

        @Test
        @DisplayName("11.14: CONFIG_REPORT_DAY + '3' → mode awaiting_weekly_time_input")
        void weeklyReportEnterTimeMode() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_DAY);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "3");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_DAY.name());
            assertThat(result.responseMessage()).contains("HH:MM");
        }

        @Test
        @DisplayName("11.15: CONFIG_REPORT_DAY — saisie heure valide '19:00'")
        void weeklyReportValidTimeInput() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_DAY);
            try {
                session.setContextData("{\"awaiting_weekly_time_input\":\"true\"}");
            } catch (Exception ignored) {}
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            settings.setWeeklyReportTime("08:00");
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "19:00");

            assertThat(settings.getWeeklyReportTime()).isEqualTo("19:00");
            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
        }

        @Test
        @DisplayName("11.16: CONFIG_REPORTS_MENU + '3' → CONFIG_REPORT_RECIPIENT")
        void configReportsToRecipient() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "3");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_RECIPIENT.name());
            assertThat(result.responseMessage()).contains("Destinataire");
        }

        @Test
        @DisplayName("11.17: CONFIG_REPORT_RECIPIENT — saisie numéro E.164 valide")
        void recipientValidE164() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_RECIPIENT);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "+237612345678");

            assertThat(settings.getReportRecipientNumber()).isEqualTo("+237612345678");
            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
            assertThat(result.responseMessage()).contains("envoyés à");
        }

        @Test
        @DisplayName("11.18: CONFIG_REPORT_RECIPIENT — saisie numéro invalide")
        void recipientInvalidNumber() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_RECIPIENT);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0612345678");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_RECIPIENT.name());
            assertThat(result.responseMessage()).contains("Format invalide");
        }

        @Test
        @DisplayName("11.19: CONFIG_REPORT_RECIPIENT — champ vide (retour au défaut)")
        void recipientEmptyResetsToNull() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_RECIPIENT);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            settings.setReportRecipientNumber("+237698765432");
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "");

            assertThat(settings.getReportRecipientNumber()).isNull();
            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
            assertThat(result.responseMessage()).contains("numéro principal");
        }

        @Test
        @DisplayName("11.20: CONFIG_REPORTS_MENU — commande invalide '4'")
        void configReportsInvalidCommand() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "4");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
            assertThat(result.responseMessage()).contains("Option invalide");
        }

        @Test
        @DisplayName("11.21: '0' dans CONFIG_REPORT_TIME → retour CONFIG_REPORTS_MENU")
        void cancelFromConfigReportTime() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_TIME);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
            assertThat(result.responseMessage()).contains("Configuration des rapports");
        }

        @Test
        @DisplayName("11.22: '0' dans CONFIG_REPORT_DAY → retour CONFIG_REPORTS_MENU")
        void cancelFromConfigReportDay() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_DAY);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "0");

            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
        }

        @Test
        @DisplayName("11.23: Redis KO non bloquant — toggle daily report")
        void redisKoDoesNotBlockToggle() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_TIME);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);
            when(redisTemplate.keys(anyString()))
                    .thenThrow(new org.springframework.data.redis.RedisConnectionFailureException("Redis KO"));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(settings.getDailyReportEnabled()).isTrue();
            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORTS_MENU.name());
            // Pas d'erreur renvoyée à l'utilisateur
            assertThat(result.responseMessage()).contains("activé");
        }

        @Test
        @DisplayName("11.24: Création automatique settings — premier accès")
        void autoCreateSettingsOnFirstAccess() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORTS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID))
                    .thenReturn(createSettings());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            verify(vendorNotificationSettingsService, atLeastOnce()).getOrCreate(VENDOR_ID);
            assertThat(result.currentState()).isEqualTo(AdminState.CONFIG_REPORT_TIME.name());
        }

        @Test
        @DisplayName("11.25: Invalidation Redis après modification Flow 4")
        void redisInvalidationAfterFlow4Modification() {
            VendorAdminSession session = createSession(AdminState.CONFIG_REPORT_TIME);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorNotificationSettings settings = createSettings();
            when(vendorNotificationSettingsService.getOrCreate(VENDOR_ID)).thenReturn(settings);
            when(vendorNotificationSettingsService.updateSettings(settings)).thenReturn(settings);

            service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            verify(redisTemplate).keys(anyString());
        }
    }

    // ──────────────────────────────────────────────
    // AC-12: Flow 5 — Paramètres bot (Story 3.6 vérification)
    // ──────────────────────────────────────────────

    @Nested
    @DisplayName("AC-12: Flow 5 — Paramètres bot")
    class BotSettingsFlow {

        @Test
        @DisplayName("12.1: MAIN_MENU + '5' → BOT_SETTINGS_MENU")
        void mainMenuToBotSettings() {
            VendorAdminSession session = createSession(AdminState.MAIN_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "5");

            assertThat(result.currentState()).isEqualTo(AdminState.BOT_SETTINGS_MENU.name());
            assertThat(result.responseMessage()).contains("Paramètres du bot");
        }

        @Test
        @DisplayName("12.2: BOT_SETTINGS_MENU + '1' → PERSONA_CONFIG_WARMTH_STREET")
        void botSettingsToWarmthStreet() {
            VendorAdminSession session = createSession(AdminState.BOT_SETTINGS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorPersona persona = new VendorPersona();
            persona.setWarmthLevelStreetMarket(3);
            persona.setWarmthLevelB2b(2);
            lenient().when(vendorPersonaRepository.findByVendorId(VENDOR_ID))
                    .thenReturn(Optional.of(persona));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "1");

            assertThat(result.currentState()).isEqualTo(AdminState.PERSONA_CONFIG_WARMTH_STREET.name());
            assertThat(result.responseMessage()).contains("Niveau chaleur Marché");
        }

        @Test
        @DisplayName("12.3: WARMTH_STREET + '3' → transition vers WARMTH_B2B")
        void warmthStreetValidInput() {
            VendorAdminSession session = createSession(AdminState.PERSONA_CONFIG_WARMTH_STREET);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorPersona persona = new VendorPersona();
            persona.setWarmthLevelStreetMarket(2);
            persona.setWarmthLevelB2b(2);
            lenient().when(vendorPersonaRepository.findByVendorId(VENDOR_ID))
                    .thenReturn(Optional.of(persona));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "3");

            assertThat(result.currentState()).isEqualTo(AdminState.PERSONA_CONFIG_WARMTH_B2B.name());
            assertThat(result.responseMessage()).contains("Niveau chaleur B2B");
        }

        @Test
        @DisplayName("12.4: WARMTH_STREET + '6' → erreur (hors plage)")
        void warmthStreetOutOfRange() {
            VendorAdminSession session = createSession(AdminState.PERSONA_CONFIG_WARMTH_STREET);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorPersona persona = new VendorPersona();
            persona.setWarmthLevelStreetMarket(3);
            lenient().when(vendorPersonaRepository.findByVendorId(VENDOR_ID))
                    .thenReturn(Optional.of(persona));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "6");

            assertThat(result.currentState()).isEqualTo(AdminState.PERSONA_CONFIG_WARMTH_STREET.name());
            assertThat(result.responseMessage()).contains("Valeur invalide");
        }

        @Test
        @DisplayName("12.5: WARMTH_STREET + 'abc' → erreur (non numérique)")
        void warmthStreetNonNumeric() {
            VendorAdminSession session = createSession(AdminState.PERSONA_CONFIG_WARMTH_STREET);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorPersona persona = new VendorPersona();
            persona.setWarmthLevelStreetMarket(3);
            lenient().when(vendorPersonaRepository.findByVendorId(VENDOR_ID))
                    .thenReturn(Optional.of(persona));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "abc");

            assertThat(result.currentState()).isEqualTo(AdminState.PERSONA_CONFIG_WARMTH_STREET.name());
            assertThat(result.responseMessage()).contains("Valeur invalide");
        }

        @Test
        @DisplayName("12.6: WARMTH_B2B + '4' → persistence + retour BOT_SETTINGS_MENU")
        void warmthB2bValidComplete() {
            VendorAdminSession session = createSession(AdminState.PERSONA_CONFIG_WARMTH_B2B);
            try {
                session.setContextData("{\"pendingWarmthStreet\":\"3\"}");
            } catch (Exception ignored) {}
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorPersona persona = new VendorPersona();
            persona.setWarmthLevelStreetMarket(2);
            persona.setWarmthLevelB2b(2);
            when(vendorPersonaRepository.findByVendorId(VENDOR_ID)).thenReturn(Optional.of(persona));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "4");

            assertThat(persona.getWarmthLevelStreetMarket()).isEqualTo(3);
            assertThat(persona.getWarmthLevelB2b()).isEqualTo(4);
            assertThat(result.currentState()).isEqualTo(AdminState.BOT_SETTINGS_MENU.name());
            assertThat(result.responseMessage()).contains("mise à jour");
        }

        @Test
        @DisplayName("12.7: WARMTH_B2B + 'abc' → erreur")
        void warmthB2bInvalid() {
            VendorAdminSession session = createSession(AdminState.PERSONA_CONFIG_WARMTH_B2B);
            try {
                session.setContextData("{\"pendingWarmthStreet\":\"3\"}");
            } catch (Exception ignored) {}
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            VendorPersona persona = new VendorPersona();
            persona.setWarmthLevelB2b(2);
            lenient().when(vendorPersonaRepository.findByVendorId(VENDOR_ID))
                    .thenReturn(Optional.of(persona));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "abc");

            assertThat(result.currentState()).isEqualTo(AdminState.PERSONA_CONFIG_WARMTH_B2B.name());
            assertThat(result.responseMessage()).contains("Valeur invalide");
        }

        @Test
        @DisplayName("12.8: BOT_SETTINGS_MENU + '2' → OVERSELL_GLOBAL_TOGGLE (hub informatif)")
        void botSettingsToOversell() {
            VendorAdminSession session = createSession(AdminState.BOT_SETTINGS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "2");

            // Transitionne vers OVERSELL_GLOBAL_TOGGLE, puis le handler redirige vers BOT_SETTINGS_MENU
            assertThat(result.currentState()).isEqualTo(AdminState.OVERSELL_GLOBAL_TOGGLE.name());
            assertThat(result.responseMessage()).contains("article par article");
        }

        @Test
        @DisplayName("12.9: BOT_SETTINGS_MENU — commande invalide '3'")
        void botSettingsInvalidCommand() {
            VendorAdminSession session = createSession(AdminState.BOT_SETTINGS_MENU);
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "3");

            assertThat(result.currentState()).isEqualTo(AdminState.BOT_SETTINGS_MENU.name());
            assertThat(result.responseMessage()).contains("Option invalide");
        }

        @Test
        @DisplayName("12.10: Persona non configuré → message erreur")
        void personaNotFoundError() {
            VendorAdminSession session = createSession(AdminState.PERSONA_CONFIG_WARMTH_B2B);
            try {
                session.setContextData("{\"pendingWarmthStreet\":\"3\"}");
            } catch (Exception ignored) {}
            when(sessionRepository.findByVendorIdAndExpiresAtAfter(eq(VENDOR_ID), any()))
                    .thenReturn(Optional.of(session));
            when(vendorPersonaRepository.findByVendorId(VENDOR_ID)).thenReturn(Optional.empty());

            AdminCommandResult result = service.processCommand(VENDOR_ID, ADMIN_PHONE, "4");

            assertThat(result.currentState()).isEqualTo(AdminState.BOT_SETTINGS_MENU.name());
            assertThat(result.responseMessage()).contains("non configuré");
        }
    }
}
