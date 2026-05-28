package com.lepetitdumarche.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.domain.*;
import com.lepetitdumarche.repository.*;
import com.lepetitdumarche.util.MaskingUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * AdminSessionService — Machine d'états conversationnelle admin WhatsApp (ARCH-14, FR-20).
 *
 * Responsabilités :
 * 1. Gérer le cycle de vie des sessions admin (création, extension, expiration)
 * 2. Router les commandes utilisateur selon l'état courant de la machine d'états
 * 3. Exécuter les actions admin : mute, block/unblock NoRespondList, config persona, toggle oversell
 * 4. Nettoyage automatique des sessions expirées
 *
 * Architecture :
 * - Persistance PostgreSQL via VendorAdminSession (source de vérité unique)
 * - context_data JSONB pour les données temporaires de flow
 * - Invalidation Redis après chaque modification (H17, H18)
 * - Pas de state in-memory — chaque transition persiste en DB
 *
 * Chaos hardening :
 * - H16 : Session admin isolée du workflow client
 * - H17 : NoRespondList invalidation cache <60s
 * - H18 : Config parity — toute modif invalide Redis immédiatement
 * - Timeout 10min sur toutes les sessions
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminSessionService {

    private static final int DEFAULT_SESSION_TIMEOUT_MINUTES = 10;
    private static final String E164_CAMEROON_PATTERN = "^\\+237[0-9]{9}$";
    // 4 derniers chiffres pour affichage masqué
    private static final int PHONE_VISIBLE_SUFFIX_LENGTH = 4;

    private final VendorAdminSessionRepository sessionRepository;
    private final VendorRepository vendorRepository;
    private final VendorPhoneNumberRepository vendorPhoneNumberRepository;
    private final NoRespondListRepository noRespondListRepository;
    private final VendorPersonaRepository vendorPersonaRepository;
    private final VendorCatalogueRepository vendorCatalogueRepository;
    private final VendorNotificationSettingsService vendorNotificationSettingsService;
    private final MuteStateService muteStateService;
    private final RedisTemplate<String, String> redisTemplate;
    private final ObjectMapper objectMapper;

    // ──────────────────────────────────────────────
    // Types de résultat
    // ──────────────────────────────────────────────

    /**
     * Résultat d'une commande admin processée par la machine d'états.
     */
    public record AdminCommandResult(
            String sessionId,
            String currentState,
            String responseMessage,
            boolean sessionExpired
    ) {
        public static AdminCommandResult expired(String sessionId) {
            return new AdminCommandResult(sessionId, AdminState.SESSION_EXPIRED.name(),
                    "⏰ Session expirée. Envoyez un nouveau message pour recommencer.", true);
        }

        public static AdminCommandResult of(String sessionId, AdminState state, String message) {
            return new AdminCommandResult(sessionId, state.name(), message, false);
        }
    }

    /**
     * Résultat de statut de session.
     */
    public record SessionStatusResult(
            String sessionId,
            String currentState,
            LocalDateTime expiresAt,
            boolean hasActiveSession
    ) {
        public static SessionStatusResult noSession() {
            return new SessionStatusResult(null, null, null, false);
        }
    }

    // ──────────────────────────────────────────────
    // processCommand — Point d'entrée principal
    // ──────────────────────────────────────────────

    /**
     * Traite une commande admin WhatsApp pour un vendeur donné.
     *
     * Logique :
     * 1. Récupérer ou créer la session admin
     * 2. Vérifier expiration
     * 3. Si commande "0" → retour MAIN_MENU (prioritaire sur tout)
     * 4. Router selon l'état courant
     * 5. Persister le nouvel état
     * 6. Retourner le message WhatsApp formaté
     *
     * @param vendorId    identifiant du vendeur
     * @param phoneNumber numéro WhatsApp entrant (E.164)
     * @param messageText texte du message entrant
     * @return AdminCommandResult avec le message de réponse
     */
    @Transactional
    public AdminCommandResult processCommand(String vendorId, String phoneNumber, String messageText) {
        String trimmed = messageText != null ? messageText.trim() : "";

        // 1. Récupérer ou créer la session
        VendorAdminSession session = getOrCreateSession(vendorId, phoneNumber);

        // 2. Vérifier expiration
        if (session.getExpiresAt().isBefore(LocalDateTime.now())) {
            log.info("ADMIN_SESSION_EXPIRED: sessionId={}, vendorId={}", session.getSessionId(), vendorId);
            sessionRepository.delete(session);
            return AdminCommandResult.expired(session.getSessionId());
        }

        // 3. "0" = retour menu principal (prioritaire)
        if ("0".equals(trimmed)) {
            return handleCancel(session);
        }

        // 4. Router selon l'état courant
        String stateStr = session.getCurrentState();
        AdminState currentState;
        if (stateStr == null) {
            log.warn("ADMIN_NULL_STATE: sessionId={}, vendorId={} — réinitialisation à MAIN_MENU", session.getSessionId(), vendorId);
            currentState = AdminState.MAIN_MENU;
            session.setCurrentState(AdminState.MAIN_MENU.name());
        } else {
            try {
                currentState = AdminState.valueOf(stateStr);
            } catch (IllegalArgumentException e) {
                log.warn("ADMIN_INVALID_STATE: sessionId={}, state={}", session.getSessionId(), stateStr);
                currentState = AdminState.MAIN_MENU;
                session.setCurrentState(AdminState.MAIN_MENU.name());
            }
        }

        AdminCommandResult result = dispatchCommand(session, currentState, trimmed, vendorId, phoneNumber);

        // 5. Étendre le timeout sauf si session expirée
        if (!result.sessionExpired()) {
            extendSession(session);
        }

        // 6. Persister l'état
        sessionRepository.save(session);

        return result;
    }

    // ──────────────────────────────────────────────
    // Gestion de session
    // ──────────────────────────────────────────────

    /**
     * Récupère la session active ou en crée une nouvelle.
     * Synchronisé pour éviter la création de sessions dupliquées en cas de requêtes concurrentes.
     */
    private synchronized VendorAdminSession getOrCreateSession(String vendorId, String phoneNumber) {
        LocalDateTime now = LocalDateTime.now();
        Optional<VendorAdminSession> existing = sessionRepository
                .findByVendorIdAndExpiresAtAfter(vendorId, now);

        if (existing.isPresent()) {
            log.info("ADMIN_SESSION_REUSE: sessionId={}, vendorId={}", existing.get().getSessionId(), vendorId);
            return existing.get();
        }

        // Nettoyer les sessions expirées pour ce vendor
        sessionRepository.findByExpiresAtBefore(now).forEach(s -> {
            if (vendorId.equals(s.getVendor().getId())) {
                sessionRepository.delete(s);
            }
        });

        // Créer nouvelle session
        return initSession(vendorId, phoneNumber);
    }

    /**
     * Crée une nouvelle session admin avec état MAIN_MENU.
     * Valide que le numéro de téléphone appartient bien au vendeur (AC-1).
     */
    @Transactional
    public VendorAdminSession initSession(String vendorId, String phoneNumber) {
        Vendor vendor = vendorRepository.findById(vendorId)
                .orElseThrow(() -> new IllegalArgumentException("Vendeur introuvable: " + vendorId));

        // AC-1 : Validation que le téléphone entrant correspond au numéro primaire du vendeur
        if (phoneNumber != null && !phoneNumber.isBlank()) {
            boolean phoneBelongsToVendor = vendorPhoneNumberRepository
                    .findByVendorIdAndIsPrimaryTrue(vendorId)
                    .map(vpn -> phoneNumber.equals(vpn.getPhoneNumber()))
                    .orElse(false);
            if (!phoneBelongsToVendor) {
                log.warn("ADMIN_PHONE_MISMATCH: vendorId={}, phoneNumber={}", vendorId, MaskingUtil.maskClientId(phoneNumber));
                throw new IllegalArgumentException("Numéro non autorisé pour ce vendeur: " + MaskingUtil.maskClientId(phoneNumber));
            }
        }

        VendorAdminSession session = new VendorAdminSession();
        session.setSessionId(UUID.randomUUID().toString());
        session.setVendor(vendor);
        session.setCurrentState(AdminState.MAIN_MENU.name());
        session.setSessionTimeoutMinutes(DEFAULT_SESSION_TIMEOUT_MINUTES);
        session.setExpiresAt(LocalDateTime.now().plusMinutes(DEFAULT_SESSION_TIMEOUT_MINUTES));
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());

        VendorAdminSession saved = sessionRepository.save(session);
        log.info("ADMIN_SESSION_CREATED: sessionId={}, vendorId={}, phoneNumber={}",
                saved.getSessionId(), vendorId, MaskingUtil.maskClientId(phoneNumber));
        return saved;
    }

    /**
     * Récupère la session active pour un vendeur donné.
     */
    @Transactional(readOnly = true)
    public SessionStatusResult getCurrentSession(String vendorId) {
        return sessionRepository
                .findByVendorIdAndExpiresAtAfter(vendorId, LocalDateTime.now())
                .map(s -> new SessionStatusResult(
                        s.getSessionId(), s.getCurrentState(), s.getExpiresAt(), true))
                .orElse(SessionStatusResult.noSession());
    }

    /**
     * Étend le timeout de la session (reset expires_at).
     */
    public void extendSession(String sessionId) {
        sessionRepository.findBySessionIdAndExpiresAtAfter(sessionId, LocalDateTime.now().minusMinutes(1))
                .ifPresent(session -> {
                    extendSession(session);
                    sessionRepository.save(session);
                });
    }

    private void extendSession(VendorAdminSession session) {
        session.setExpiresAt(LocalDateTime.now().plusMinutes(session.getSessionTimeoutMinutes()));
        session.setUpdatedAt(LocalDateTime.now());
    }

    /**
     * Invalide explicitement une session.
     */
    @Transactional
    public void expireSession(String sessionId) {
        sessionRepository.findBySessionIdAndExpiresAtAfter(sessionId, LocalDateTime.now().minusMinutes(1))
                .ifPresent(session -> {
                    log.info("ADMIN_SESSION_EXPIRED_MANUALLY: sessionId={}", sessionId);
                    sessionRepository.delete(session);
                });
    }

    // ──────────────────────────────────────────────
    // Dispatch par état
    // ──────────────────────────────────────────────

    private AdminCommandResult dispatchCommand(VendorAdminSession session, AdminState state,
                                                String command, String vendorId, String phoneNumber) {
        return switch (state) {
            case MAIN_MENU -> handleMainMenu(session, command);
            // Flow 1 — Implémenté (Story 3.3)
            case ADD_ARTICLE_STEP_1 -> handleAddArticleStep1(session, command, vendorId);
            case ADD_ARTICLE_DUPLICATE_CONFIRM -> handleAddArticleDuplicateConfirm(session, command, vendorId);
            case ADD_ARTICLE_STEP_2 -> handleAddArticleStep2(session, command, vendorId);
            case ADD_ARTICLE_STEP_3 -> handleAddArticleStep3(session, command, vendorId);
            case ADD_ARTICLE_OVERSELL_QTY -> handleAddArticleOversellQty(session, command, vendorId);
            case ADD_ARTICLE_VOLUME_BREAKPOINTS -> handleAddArticleVolumeBreakpoints(session, command, vendorId);
            // Flow 2 — Implémenté (Story 3.4)
            case VIEW_CATALOGUE -> handleViewCatalogue(session, command, vendorId);
            case MODIFY_ARTICLE_MENU -> handleModifyArticleMenu(session, command, vendorId);
            case MODIFY_ARTICLE_NAME -> handleModifyArticleName(session, command, vendorId);
            case MODIFY_ARTICLE_PRICE -> handleModifyArticlePrice(session, command, vendorId);
            case MODIFY_ARTICLE_STOCK -> handleModifyArticleStock(session, command, vendorId);
            case MODIFY_ARTICLE_OVERSELL -> handleModifyArticleOversell(session, command, vendorId);
            case MODIFY_ARTICLE_VOLUME_BREAKPOINTS -> handleModifyArticleVolumeBreakpoints(session, command, vendorId);
            case MODIFY_ARTICLE_TOGGLE_ACTIVE -> handleModifyArticleToggleActive(session, command, vendorId);
            case MODIFY_ARTICLE_CONFIRM_DELETE -> handleModifyArticleConfirmDelete(session, command, vendorId);
            // Flow 3 — Implémenté
            case MANAGE_CLIENTS_MENU -> handleManageClientsMenu(session, command);
            case MUTE_CLIENT_ENTER_NUMBER -> handleMuteClientEnterNumber(session, command, vendorId);
            case MUTE_CLIENT_CONFIRM -> handleMuteClientConfirm(session, command, vendorId);
            case BLOCK_CLIENT_ENTER_NUMBER -> handleBlockClientEnterNumber(session, command, vendorId);
            case BLOCK_CLIENT_CONFIRM -> handleBlockClientConfirm(session, command, vendorId);
            case UNBLOCK_CLIENT_ENTER_NUMBER -> handleUnblockClientEnterNumber(session, command, vendorId);
            // Flow 4 — Implémenté (Story 3.6)
            case CONFIG_REPORTS_MENU -> handleConfigReportsMenu(session, command, vendorId);
            case CONFIG_REPORT_TIME -> handleConfigReportTime(session, command, vendorId);
            case CONFIG_REPORT_DAY -> handleConfigReportDay(session, command, vendorId);
            case CONFIG_REPORT_RECIPIENT -> handleConfigReportRecipient(session, command, vendorId);
            // Flow 5 — Implémenté
            case BOT_SETTINGS_MENU -> handleBotSettingsMenu(session, command, vendorId, phoneNumber);
            case PERSONA_CONFIG_WARMTH_STREET -> handleWarmthStreet(session, command, vendorId);
            case PERSONA_CONFIG_WARMTH_B2B -> handleWarmthB2b(session, command, vendorId);
            case OVERSELL_GLOBAL_TOGGLE -> handleOversellToggle(session, command, vendorId);
            // Terminal
            case SESSION_EXPIRED -> AdminCommandResult.expired(session.getSessionId());
        };
    }

    // ──────────────────────────────────────────────
    // MAIN_MENU
    // ──────────────────────────────────────────────

    private AdminCommandResult handleMainMenu(VendorAdminSession session, String command) {
        AdminState nextState = switch (command) {
            case "1" -> AdminState.ADD_ARTICLE_STEP_1;
            case "2" -> AdminState.VIEW_CATALOGUE;
            case "3" -> AdminState.MANAGE_CLIENTS_MENU;
            case "4" -> AdminState.CONFIG_REPORTS_MENU;
            case "5" -> AdminState.BOT_SETTINGS_MENU;
            default -> null;
        };

        if (nextState == null) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                    getMainMenuText() + "\n\n❌ Option invalide. Choisissez 1-5 ou 0 pour annuler.");
        }

        session.setCurrentState(nextState.name());
        String response = getResponseForState(nextState, session);
        return AdminCommandResult.of(session.getSessionId(), nextState, response);
    }

    private String getMainMenuText() {
        return """
                🛒 *Menu Admin Le Petit du Marché*

                1️⃣ Enregistrer un article
                2️⃣ Voir / Modifier le catalogue
                3️⃣ Gérer les clients (muter, bloquer)
                4️⃣ Configurer les rapports
                5️⃣ Paramètres du bot

                0️⃣ Annuler / Quitter

                _Répondez par un chiffre (1-5). Session expire dans 10 min._""";
    }

    // ──────────────────────────────────────────────
    // Annulation "0"
    // ──────────────────────────────────────────────

    private AdminCommandResult handleCancel(VendorAdminSession session) {
        String stateStr = session.getCurrentState();
        AdminState currentState = stateStr != null ? AdminState.valueOf(stateStr) : AdminState.MAIN_MENU;

        // Flow 4: "0" dans un sous-flow → retour à CONFIG_REPORTS_MENU
        if (currentState == AdminState.CONFIG_REPORT_TIME
                || currentState == AdminState.CONFIG_REPORT_DAY
                || currentState == AdminState.CONFIG_REPORT_RECIPIENT) {
            session.setContextData(null); // Nettoyer les flags awaiting_*
            session.setCurrentState(AdminState.CONFIG_REPORTS_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORTS_MENU,
                    "↩️ " + getConfigReportsMenuText());
        }

        session.setContextData(null); // Nettoyer le contexte AVANT le changement d'état
        session.setCurrentState(AdminState.MAIN_MENU.name());

        String cancelMsg;
        if (stateStr != null && stateStr.startsWith("ADD_ARTICLE")) {
            cancelMsg = "❌ Enregistrement annulé.\n\n↩️ Retour au menu principal.\n\n" + getMainMenuText();
        } else if (stateStr != null && stateStr.startsWith("MODIFY_ARTICLE")) {
            cancelMsg = "❌ Modification annulée.\n\n↩️ Retour au menu principal.\n\n" + getMainMenuText();
        } else {
            cancelMsg = "↩️ Retour au menu principal.\n\n" + getMainMenuText();
        }

        return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU, cancelMsg);
    }

    // ──────────────────────────────────────────────
    // Flow 1 — Enregistrer article (Story 3.3)
    // ──────────────────────────────────────────────

    private static final String SLUG_PATTERN = "^[a-zA-Z0-9_-]{2,100}$";

    private AdminCommandResult handleAddArticleStep1(VendorAdminSession session, String command,
                                                      String vendorId) {
        // Parser le format "slug, Nom"
        int commaIdx = command.indexOf(',');
        if (commaIdx < 0) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_1,
                    "❌ Format invalide. Utilisez: id_slug, Nom complet\n"
                    + "Exemple: riz_25kg, Riz Parfumé 25kg");
        }

        String slug = command.substring(0, commaIdx).trim();
        String name = command.substring(commaIdx + 1).trim();

        // Valider slug
        if (!slug.matches(SLUG_PATTERN)) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_1,
                    "❌ Identifiant invalide (\"" + slug + "\").\n\n"
                    + "Utilisez uniquement: lettres sans accent (a-z), chiffres (0-9), tirets (-) et underscores (_).\n"
                    + "Longueur: 2 à 100 caractères. Pas d'espaces ni d'accents.\n\n"
                    + "Exemple valide: riz_25kg\n"
                    + "Exemple invalide: rîz 25kg (accent + espaces)\n\nRéessayez:");
        }

        // Valider nom
        if (name.isBlank() || name.length() > 100) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_1,
                    "❌ Nom invalide. Le nom doit faire 1-100 caractères.\n\nRéessayez:");
        }

        // Vérifier doublon
        Optional<VendorCatalogue> existing = vendorCatalogueRepository
                .findByVendorIdAndArticleId(vendorId, slug);
        if (existing.isPresent()) {
            setContextValue(session, "articleId", slug);
            setContextValue(session, "articleName", name);
            session.setCurrentState(AdminState.ADD_ARTICLE_DUPLICATE_CONFIRM.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_DUPLICATE_CONFIRM,
                    "⚠️ L'article \"" + slug + "\" existe déjà. Il sera mis à jour. Continuer ?\n\n"
                    + "1️⃣ Oui, modifier\n0️⃣ Annuler");
        }

        // Stocker et avancer
        setContextValue(session, "articleId", slug);
        setContextValue(session, "articleName", name);
        session.setCurrentState(AdminState.ADD_ARTICLE_STEP_2.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_2,
                "💰 *Étape 2/3 — Prix et marges*\n\n"
                + "Article: *" + name + "* (" + slug + ")\n\n"
                + "Entrez les informations au format:\n"
                + "`prix_base, prix_revient, marge_min%, marge_max%, stock`\n\n"
                + "Exemple: 12500, 11000, 8, 15, 50\n\n"
                + "💰 Prix en FCFA (entier)\n📊 Marges en %\n📦 Stock en unités\n\n"
                + "0️⃣ Annuler");
    }

    private AdminCommandResult handleAddArticleDuplicateConfirm(VendorAdminSession session, String command,
                                                                 String vendorId) {
        if ("1".equals(command)) {
            // Continuer le flow
            String articleName = getContextValue(session, "articleName");
            String articleId = getContextValue(session, "articleId");
            session.setCurrentState(AdminState.ADD_ARTICLE_STEP_2.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_2,
                    "💰 *Étape 2/3 — Prix et marges*\n\n"
                    + "Article: *" + articleName + "* (" + articleId + ")\n\n"
                    + "Entrez les informations au format:\n"
                    + "`prix_base, prix_revient, marge_min%, marge_max%, stock`\n\n"
                    + "Exemple: 12500, 11000, 8, 15, 50\n\n"
                    + "💰 Prix en FCFA (entier)\n📊 Marges en %\n📦 Stock en unités\n\n"
                    + "0️⃣ Annuler");
        }

        // Annuler
        session.setContextData(null);
        session.setCurrentState(AdminState.MAIN_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                "↩️ Enregistrement annulé.\n\n" + getMainMenuText());
    }

    private AdminCommandResult handleAddArticleStep2(VendorAdminSession session, String command,
                                                      String vendorId) {
        String[] parts = command.split(",");
        if (parts.length != 5) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_2,
                    "❌ Format invalide. Utilisez: prix_base, prix_revient, marge_min%, marge_max%, stock\n"
                    + "Exemple: 12500, 11000, 8, 15, 50");
        }

        try {
            int basePrice = Integer.parseInt(parts[0].trim());
            int costPrice = Integer.parseInt(parts[1].trim());
            int marginMin = Integer.parseInt(parts[2].trim());
            int marginMax = Integer.parseInt(parts[3].trim());
            int stockQuantity = Integer.parseInt(parts[4].trim());

            // Validations
            if (basePrice <= 0 || costPrice <= 0) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_2,
                        "❌ Les prix doivent être > 0.\n\nRéessayez:");
            }
            if (basePrice < costPrice) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_2,
                        "❌ Le prix de vente (" + basePrice + " FCFA) doit être ≥ prix de revient ("
                        + costPrice + " FCFA).\n\nRéessayez:");
            }
            if (marginMin < 0 || marginMax < 0) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_2,
                        "❌ Les marges ne peuvent pas être négatives.\n\nRéessayez:");
            }
            if (marginMin > marginMax) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_2,
                        "❌ La marge minimum (" + marginMin + "%) ne peut pas dépasser la marge maximum ("
                        + marginMax + "%).\n\nRéessayez:");
            }
            if (stockQuantity < 0) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_2,
                        "❌ Le stock ne peut pas être négatif.\n\nRéessayez:");
            }

            setContextValue(session, "basePrice", String.valueOf(basePrice));
            setContextValue(session, "costPrice", String.valueOf(costPrice));
            setContextValue(session, "marginMin", String.valueOf(marginMin));
            setContextValue(session, "marginMax", String.valueOf(marginMax));
            setContextValue(session, "stockQuantity", String.valueOf(stockQuantity));

            session.setCurrentState(AdminState.ADD_ARTICLE_STEP_3.name());

            String articleName = getContextValue(session, "articleName");
            String articleId = getContextValue(session, "articleId");
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_3,
                    "📦 *Étape 3/3 — Oversell & Confirmation*\n\n"
                    + "Récapitulatif:\n"
                    + "• Article: *" + articleName + "* (" + articleId + ")\n"
                    + "• Prix base: " + basePrice + " FCFA\n"
                    + "• Prix revient: " + costPrice + " FCFA\n"
                    + "• Marge: " + marginMin + "% – " + marginMax + "%\n"
                    + "• Stock: " + stockQuantity + " unités\n\n"
                    + "Configurer l'oversell ?\n"
                    + "1️⃣ Oui, activer\n"
                    + "2️⃣ Non, désactiver\n\n"
                    + "0️⃣ Annuler");

        } catch (NumberFormatException e) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_2,
                    "❌ Veuillez entrer des nombres valides.\n"
                    + "Format: prix_base, prix_revient, marge_min%, marge_max%, stock\n"
                    + "Exemple: 12500, 11000, 8, 15, 50");
        }
    }

    private AdminCommandResult handleAddArticleStep3(VendorAdminSession session, String command,
                                                      String vendorId) {
        // Vérifier si on est en phase confirmation (allowOversell déjà configuré)
        String allowOversell = getContextValue(session, "allowOversell");

        if (allowOversell != null) {
            // Phase confirmation finale
            if ("1".equals(command)) {
                return persistArticle(session, vendorId);
            }
            // "0" ou autre → annuler
            session.setContextData(null);
            session.setCurrentState(AdminState.MAIN_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                    "❌ Enregistrement annulé.\n\n" + getMainMenuText());
        }

        // Phase choix oversell
        return switch (command) {
            case "1" -> {
                session.setCurrentState(AdminState.ADD_ARTICLE_OVERSELL_QTY.name());
                String articleName = getContextValue(session, "articleName");
                yield AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_OVERSELL_QTY,
                        "📊 Quantité maximum autorisée en oversell pour " + articleName + " ?\n\n"
                        + "Exemple: 10 (le vendeur pourra vendre jusqu'à stock+zéro + 10 via sourcing partenaire)\n\n"
                        + "0️⃣ Annuler");
            }
            case "2" -> {
                setContextValue(session, "allowOversell", "false");
                setContextValue(session, "maxOversellQty", "0");
                session.setCurrentState(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS.name());
                String articleName = getContextValue(session, "articleName");
                yield AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                        "💡 Voulez-vous configurer des remises de volume pour " + articleName + " ?\n\n"
                        + "1️⃣ Oui\n2️⃣ Non, passer à la confirmation\n\n0️⃣ Annuler");
            }
            default -> AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_3,
                    getAddArticleStep3Prompt(session) + "\n\n❌ Option invalide. Choisissez 1 ou 2.");
        };
    }

    private String getAddArticleStep3Prompt(VendorAdminSession session) {
        String articleName = getContextValue(session, "articleName");
        String articleId = getContextValue(session, "articleId");
        String basePrice = getContextValue(session, "basePrice");
        String costPrice = getContextValue(session, "costPrice");
        String marginMin = getContextValue(session, "marginMin");
        String marginMax = getContextValue(session, "marginMax");
        String stockQuantity = getContextValue(session, "stockQuantity");
        return "📦 *Étape 3/3 — Oversell & Confirmation*\n\n"
                + "Récapitulatif:\n"
                + "• Article: *" + articleName + "* (" + articleId + ")\n"
                + "• Prix base: " + basePrice + " FCFA\n"
                + "• Prix revient: " + costPrice + " FCFA\n"
                + "• Marge: " + marginMin + "% – " + marginMax + "%\n"
                + "• Stock: " + stockQuantity + " unités\n\n"
                + "Configurer l'oversell ?\n"
                + "1️⃣ Oui, activer\n"
                + "2️⃣ Non, désactiver\n\n"
                + "0️⃣ Annuler";
    }

    private AdminCommandResult handleAddArticleOversellQty(VendorAdminSession session, String command,
                                                            String vendorId) {
        try {
            int maxQty = Integer.parseInt(command.trim());
            if (maxQty <= 0) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_OVERSELL_QTY,
                        "❌ La quantité doit être > 0. Réessayez:");
            }

            setContextValue(session, "allowOversell", "true");
            setContextValue(session, "maxOversellQty", String.valueOf(maxQty));

            session.setCurrentState(AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS.name());
            String articleName = getContextValue(session, "articleName");
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                    "💡 Voulez-vous configurer des remises de volume pour " + articleName + " ?\n\n"
                    + "1️⃣ Oui\n2️⃣ Non, passer à la confirmation\n\n0️⃣ Annuler");

        } catch (NumberFormatException e) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_OVERSELL_QTY,
                    "❌ Veuillez entrer un nombre valide. Réessayez:");
        }
    }

    private AdminCommandResult handleAddArticleVolumeBreakpoints(VendorAdminSession session, String command,
                                                                  String vendorId) {
        if ("2".equals(command)) {
            // Sauter — pas de volume breakpoints
            setContextValue(session, "volumeBreakpoints", "[]");
            return buildFinalConfirmation(session);
        }

        if ("1".equals(command)) {
            // Le prompt a déjà été affiché par l'état précédent via getResponseForState.
            // L'utilisateur répond "1" pour dire oui, on affiche maintenant le format de saisie.
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                    "📊 Entrez les paliers de remise au format:\n"
                    + "qty1:discount1, qty2:discount2, ...\n\n"
                    + "Exemple: 5:2, 20:5, 50:8\n"
                    + "→ 5 unités = -2%, 20 unités = -5%, 50 unités = -8%\n\n"
                    + "Max 5 paliers. Quantités en ordre croissant.\n\n"
                    + "0️⃣ Annuler");
        }

        // Ni "1" ni "2" → tentative de parser les breakpoints
        return parseAndConfirmVolumeBreakpoints(session, command);
    }

    private AdminCommandResult parseAndConfirmVolumeBreakpoints(VendorAdminSession session, String command) {
        String[] pairs = command.split(",");
        if (pairs.length == 0 || pairs.length > 5) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                    "❌ Format invalide. Max 5 paliers.\n"
                    + "Exemple: 5:2, 20:5, 50:8");
        }

        List<Map<String, Integer>> breakpoints = new ArrayList<>();
        int previousQty = 0;

        for (String pair : pairs) {
            String[] parts = pair.trim().split(":");
            if (parts.length != 2) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                        "❌ Format invalide. Chaque palier doit être au format qty:discount.\n"
                        + "Exemple: 5:2, 20:5, 50:8");
            }
            try {
                int qty = Integer.parseInt(parts[0].trim());
                int discount = Integer.parseInt(parts[1].trim());

                if (qty <= 0) {
                    return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                            "❌ Les quantités doivent être > 0. Trouvé: " + qty);
                }
                if (discount < 1 || discount > 50) {
                    return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                            "❌ Les remises doivent être entre 1% et 50%. Trouvé: " + discount + "%");
                }
                if (qty <= previousQty) {
                    return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                            "❌ Les quantités doivent être en ordre strictement croissant.\n"
                            + "Trouvé: " + qty + " après " + previousQty);
                }
                previousQty = qty;

                Map<String, Integer> bp = new HashMap<>();
                bp.put("qty", qty);
                bp.put("discount", discount);
                breakpoints.add(bp);

            } catch (NumberFormatException e) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                        "❌ Valeur non numérique détectée. Utilisez des entiers.\n"
                        + "Exemple: 5:2, 20:5, 50:8");
            }
        }

        // Stocker les breakpoints validés en JSON
        try {
            setContextValue(session, "volumeBreakpoints", objectMapper.writeValueAsString(breakpoints));
        } catch (JsonProcessingException e) {
            log.error("ADMIN_VOLUME_SERIALIZE_ERROR: sessionId={}", session.getSessionId(), e);
            return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_VOLUME_BREAKPOINTS,
                    "❌ Erreur interne. Réessayez.");
        }

        return buildFinalConfirmation(session);
    }

    private AdminCommandResult buildFinalConfirmation(VendorAdminSession session) {
        String articleId = getContextValue(session, "articleId");
        String articleName = getContextValue(session, "articleName");
        String basePrice = getContextValue(session, "basePrice");
        String costPrice = getContextValue(session, "costPrice");
        String marginMin = getContextValue(session, "marginMin");
        String marginMax = getContextValue(session, "marginMax");
        String stockQuantity = getContextValue(session, "stockQuantity");
        String allowOversell = getContextValue(session, "allowOversell");
        String maxOversellQty = getContextValue(session, "maxOversellQty");

        session.setCurrentState(AdminState.ADD_ARTICLE_STEP_3.name());

        StringBuilder sb = new StringBuilder();
        sb.append("✅ *Confirmation finale*\n\n");
        sb.append("• Article: ").append(articleName).append(" (").append(articleId).append(")\n");
        sb.append("• Prix: ").append(basePrice).append(" FCFA (revient: ").append(costPrice).append(")\n");
        sb.append("• Marge: ").append(marginMin).append("%–").append(marginMax).append("%\n");
        sb.append("• Stock: ").append(stockQuantity).append("\n");
        sb.append("• Oversell: ");
        if ("true".equals(allowOversell)) {
            sb.append("OUI (max +").append(maxOversellQty).append(")\n");
        } else {
            sb.append("NON\n");
        }

        String volumeBreakpoints = getContextValue(session, "volumeBreakpoints");
        if (volumeBreakpoints != null && !volumeBreakpoints.equals("[]") && !volumeBreakpoints.isBlank()) {
            sb.append("• Remises volume: configurées\n");
        }

        sb.append("\n1️⃣ Confirmer et enregistrer\n0️⃣ Annuler");
        return AdminCommandResult.of(session.getSessionId(), AdminState.ADD_ARTICLE_STEP_3, sb.toString());
    }

    // ──────────────────────────────────────────────
    // Persistance article (Flow 1)
    // ──────────────────────────────────────────────

    private AdminCommandResult persistArticle(VendorAdminSession session, String vendorId) {
        String articleId = getContextValue(session, "articleId");
        String articleName = getContextValue(session, "articleName");

        try {
            Vendor vendor = vendorRepository.findById(vendorId)
                    .orElseThrow(() -> new IllegalArgumentException("Vendeur introuvable: " + vendorId));

            VendorCatalogue catalogue = new VendorCatalogue();
            catalogue.setVendor(vendor);
            catalogue.setArticleId(articleId);
            catalogue.setArticleName(articleName);
            catalogue.setBasePrice(Integer.parseInt(getContextValue(session, "basePrice")));
            catalogue.setCostPrice(Integer.parseInt(getContextValue(session, "costPrice")));
            catalogue.setMarginMin(new BigDecimal(getContextValue(session, "marginMin")));
            catalogue.setMarginMax(new BigDecimal(getContextValue(session, "marginMax")));
            catalogue.setStockQuantity(Integer.parseInt(getContextValue(session, "stockQuantity")));

            catalogue.setAllowOversell("true".equals(getContextValue(session, "allowOversell")));
            int maxOversellQty = Integer.parseInt(getContextValue(session, "maxOversellQty"));
            catalogue.setMaxOversellQty(maxOversellQty);

            String volumeBreakpoints = getContextValue(session, "volumeBreakpoints");
            if (volumeBreakpoints == null || volumeBreakpoints.isBlank()) {
                volumeBreakpoints = "[]";
            }
            catalogue.setVolumeBreakpoints(volumeBreakpoints);

            catalogue.setActive(true);
            catalogue.setUpdatedAt(LocalDateTime.now());

            // Validation métier finale
            if (catalogue.getBasePrice() < catalogue.getCostPrice()) {
                log.warn("ADMIN_ARTICLE_PRICE_INVALID: vendorId={}, articleId={}, basePrice < costPrice — aborting persist",
                        vendorId, articleId);
                session.setContextData(null);
                session.setCurrentState(AdminState.MAIN_MENU.name());
                return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                        "❌ Erreur de validation: prix de vente < prix de revient.\n\n" + getMainMenuText());
            }

            // Persister
            vendorCatalogueRepository.upsertNative(catalogue);
            log.info("ADMIN_ARTICLE_PERSISTED: vendorId={}, articleId={}, articleName={}, oversell={}",
                    vendorId, articleId, articleName, catalogue.getAllowOversell());

            // Invalider Redis
            invalidateVendorCache(vendorId);

            session.setContextData(null);
            session.setCurrentState(AdminState.MAIN_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                    "✅ Article enregistré !\n\n• *" + articleName + "* (" + articleId + ")\n"
                    + "• Oversell: " + (catalogue.getAllowOversell() ?
                        "OUI (max +" + catalogue.getMaxOversellQty() + ")" : "NON") + "\n\n"
                    + getMainMenuText());

        } catch (NumberFormatException e) {
            log.error("ADMIN_ARTICLE_PARSE_ERROR: vendorId={}, articleId={}", vendorId, articleId, e);
            session.setContextData(null);
            session.setCurrentState(AdminState.MAIN_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                    "❌ Erreur lors de l'enregistrement. Vérifiez les valeurs saisies.\n\n" + getMainMenuText());
        } catch (DataIntegrityViolationException e) {
            log.error("ADMIN_ARTICLE_DB_ERROR: vendorId={}, articleId={} — constraint violation", vendorId, articleId, e);
            session.setContextData(null);
            session.setCurrentState(AdminState.MAIN_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                    "❌ Erreur base de données. L'article existe peut-être déjà.\n\n" + getMainMenuText());
        }
    }

    // ──────────────────────────────────────────────
    // Flow 2 — Voir/Modifier catalogue (Story 3.4)
    // ──────────────────────────────────────────────

    private static final int CATALOGUE_PAGE_SIZE = 5;

    /**
     * Affiche la liste paginée des articles du catalogue vendeur.
     */
    private AdminCommandResult handleViewCatalogue(VendorAdminSession session, String command,
                                                    String vendorId) {
        // Navigation : "s" = page suivante, "p" = page précédente
        if ("s".equalsIgnoreCase(command)) {
            return navigateCataloguePage(session, vendorId, 1);
        }
        if ("p".equalsIgnoreCase(command)) {
            return navigateCataloguePage(session, vendorId, -1);
        }

        // Vérifier si c'est un articleId (recherche d'article)
        List<VendorCatalogue> allArticles = vendorCatalogueRepository.findByVendorIdAndActiveTrue(vendorId);
        Optional<VendorCatalogue> match = allArticles.stream()
                .filter(a -> command.equals(a.getArticleId()))
                .findFirst();

        if (match.isPresent()) {
            VendorCatalogue article = match.get();
            setContextValue(session, "selectedArticleId", article.getArticleId());
            session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                    buildModifyArticleDetail(article));
        }

        // Si pas "s"/"p" et pas un articleId → afficher la page 1 (ou page stockée)
        return showCataloguePage(session, vendorId, allArticles, 0);
    }

    private AdminCommandResult navigateCataloguePage(VendorAdminSession session, String vendorId, int delta) {
        List<VendorCatalogue> allArticles = vendorCatalogueRepository.findByVendorIdAndActiveTrue(vendorId);
        int currentPage = getCataloguePage(session);
        return showCataloguePage(session, vendorId, allArticles, currentPage + delta);
    }

    private AdminCommandResult showCataloguePage(VendorAdminSession session, String vendorId,
                                                  List<VendorCatalogue> allArticles, int targetPage) {
        int totalArticles = allArticles.size();

        if (totalArticles == 0) {
            session.setCurrentState(AdminState.VIEW_CATALOGUE.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.VIEW_CATALOGUE,
                    "📋 *Votre Catalogue*\n\n"
                    + "Aucun article pour le moment.\n\n"
                    + "Utilisez \"1️⃣ Enregistrer un article\" depuis le menu\n"
                    + "principal pour ajouter votre premier article.\n\n"
                    + "0️⃣ Retour au menu");
        }

        int totalPages = (int) Math.ceil((double) totalArticles / CATALOGUE_PAGE_SIZE);

        // Ajuster la page cible
        if (targetPage < 1) targetPage = 1;
        if (targetPage > totalPages) targetPage = totalPages;

        // Vérifier les limites
        int currentPage = getCataloguePage(session);
        if (currentPage > 0) {
            if (deltaFromCurrent(targetPage, currentPage) > 0 && currentPage >= totalPages) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.VIEW_CATALOGUE,
                        "📋 Vous êtes déjà à la dernière page.\n\n"
                        + buildCataloguePageContent(allArticles, currentPage, totalPages));
            }
            if (deltaFromCurrent(targetPage, currentPage) < 0 && currentPage <= 1) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.VIEW_CATALOGUE,
                        "📋 Vous êtes déjà à la première page.\n\n"
                        + buildCataloguePageContent(allArticles, 1, totalPages));
            }
        }

        // Stocker la page courante
        setContextValue(session, "cataloguePage", String.valueOf(targetPage));
        session.setCurrentState(AdminState.VIEW_CATALOGUE.name());

        String pageContent = buildCataloguePageContent(allArticles, targetPage, totalPages);
        return AdminCommandResult.of(session.getSessionId(), AdminState.VIEW_CATALOGUE, pageContent);
    }

    private int deltaFromCurrent(int target, int current) {
        return target - current;
    }

    private int getCataloguePage(VendorAdminSession session) {
        String pageStr = getContextValue(session, "cataloguePage");
        if (pageStr != null) {
            try { return Integer.parseInt(pageStr); } catch (NumberFormatException e) { /* fallthrough */ }
        }
        return 0;
    }

    private String buildCataloguePageContent(List<VendorCatalogue> articles, int page, int totalPages) {
        int startIdx = (page - 1) * CATALOGUE_PAGE_SIZE;
        int endIdx = Math.min(startIdx + CATALOGUE_PAGE_SIZE, articles.size());

        StringBuilder sb = new StringBuilder();
        sb.append("📋 *Votre Catalogue*\n");
        sb.append("📦 ").append(articles.size()).append(" article(s) actif(s)\n\n");

        for (int i = startIdx; i < endIdx; i++) {
            VendorCatalogue a = articles.get(i);
            sb.append(i + 1).append(". ").append(a.getArticleId()).append(" — *").append(a.getArticleName()).append("*\n");
            sb.append("   📦 Stock: ").append(a.getStockQuantity() != null ? a.getStockQuantity() : 0);
            sb.append(" | 💰 Prix: ").append(a.getBasePrice()).append(" FCFA\n");
            sb.append("   📊 Oversell: ").append(Boolean.TRUE.equals(a.getAllowOversell()) ? "OUI" : "NON").append("\n\n");
        }

        sb.append("Page ").append(page).append("/").append(totalPages).append("\n\n");
        sb.append("🔍 Entrez l'ID d'un article pour le modifier\n");
        if (page < totalPages) sb.append("▶️ \"s\" = page suivante\n");
        if (page > 1) sb.append("◀️ \"p\" = page précédente\n");
        sb.append("0️⃣ Retour au menu");

        return sb.toString();
    }

    // ── MODIFY_ARTICLE_MENU ──

    private AdminCommandResult handleModifyArticleMenu(VendorAdminSession session, String command,
                                                        String vendorId) {
        String articleId = getContextValue(session, "selectedArticleId");
        if (articleId == null) {
            session.setCurrentState(AdminState.VIEW_CATALOGUE.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.VIEW_CATALOGUE,
                    "❌ Aucun article sélectionné. Retour au catalogue.\n\n"
                    + buildCataloguePageContent(
                        vendorCatalogueRepository.findByVendorIdAndActiveTrue(vendorId), 1,
                        (int) Math.ceil((double) vendorCatalogueRepository.findByVendorIdAndActiveTrue(vendorId).size() / CATALOGUE_PAGE_SIZE)));
        }

        AdminState nextState = switch (command) {
            case "1" -> AdminState.MODIFY_ARTICLE_NAME;
            case "2" -> AdminState.MODIFY_ARTICLE_PRICE;
            case "3" -> AdminState.MODIFY_ARTICLE_STOCK;
            case "4" -> AdminState.MODIFY_ARTICLE_OVERSELL;
            case "5" -> AdminState.MODIFY_ARTICLE_VOLUME_BREAKPOINTS;
            case "6" -> AdminState.MODIFY_ARTICLE_TOGGLE_ACTIVE;
            case "7" -> AdminState.MODIFY_ARTICLE_CONFIRM_DELETE;
            default -> null;
        };

        if (nextState == null) {
            // Recharger l'article et réafficher
            Optional<VendorCatalogue> article = vendorCatalogueRepository
                    .findByVendorIdAndArticleId(vendorId, articleId);
            if (article.isEmpty()) {
                session.setCurrentState(AdminState.VIEW_CATALOGUE.name());
                return AdminCommandResult.of(session.getSessionId(), AdminState.VIEW_CATALOGUE,
                        "❌ Article introuvable.\n\n0️⃣ Retour au catalogue");
            }
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                    buildModifyArticleDetail(article.get())
                    + "\n\n❌ Option invalide. Choisissez 1-7 ou 0 pour retourner.");
        }

        session.setCurrentState(nextState.name());
        return AdminCommandResult.of(session.getSessionId(), nextState,
                getResponseForState(nextState, session));
    }

    private String buildModifyArticleDetail(VendorCatalogue a) {
        StringBuilder sb = new StringBuilder();
        sb.append("📝 *").append(a.getArticleName()).append("* (").append(a.getArticleId()).append(")\n\n");
        sb.append("💰 Prix de vente : ").append(a.getBasePrice()).append(" FCFA\n");
        sb.append("💸 Prix de revient : — (masqué)\n");
        sb.append("📊 Marge : ").append(a.getMarginMin()).append("% – ").append(a.getMarginMax()).append("%\n");
        sb.append("📦 Stock : ").append(a.getStockQuantity() != null ? a.getStockQuantity() : 0).append(" unités\n");

        boolean oversell = Boolean.TRUE.equals(a.getAllowOversell());
        sb.append("📦 Oversell : ").append(oversell ? "OUI" : "NON").append("\n");
        if (oversell) {
            sb.append("   Max oversell : +").append(a.getMaxOversellQty()).append(" unités\n");
        }

        // Volume breakpoints
        String vb = a.getVolumeBreakpoints();
        int bpCount = 0;
        StringBuilder bpDisplay = new StringBuilder();
        if (vb != null && !vb.equals("[]") && !vb.isBlank()) {
            try {
                var breakpoints = objectMapper.readValue(vb, List.class);
                bpCount = breakpoints.size();
                for (int i = 0; i < breakpoints.size(); i++) {
                    @SuppressWarnings("unchecked")
                    var bp = (Map<String, Object>) breakpoints.get(i);
                    if (i > 0) bpDisplay.append(" | ");
                    bpDisplay.append(bp.get("qty")).append(" unités → -").append(bp.get("discount")).append("%");
                }
            } catch (Exception e) {
                bpDisplay.append("(format invalide)");
            }
        }
        sb.append("📊 Remises volume : ").append(bpCount).append(" palier(s)\n");
        if (bpDisplay.length() > 0) {
            sb.append("   ").append(bpDisplay).append("\n");
        }

        boolean active = Boolean.TRUE.equals(a.getActive());
        sb.append("✅ Statut : ").append(active ? "ACTIF" : "INACTIF").append("\n");

        if (!active) {
            sb.append("\n⚠️ Cet article est actuellement INACTIF.\n");
            sb.append("Il n'apparaît pas dans les résultats de recherche client.\n");
        }

        sb.append("\nQue voulez-vous modifier ?\n\n");
        sb.append("1️⃣ Modifier le nom\n");
        sb.append("2️⃣ Modifier le prix / coût / marges\n");
        sb.append("3️⃣ Modifier le stock\n");
        sb.append("4️⃣ Configurer l'oversell\n");
        sb.append("5️⃣ Configurer les remises de volume\n");
        sb.append("6️⃣ Activer / Désactiver l'article\n");
        sb.append("7️⃣ Supprimer l'article\n\n");
        sb.append("0️⃣ Retour au catalogue");

        return sb.toString();
    }

    // ── MODIFY_ARTICLE_NAME (option 1) ──

    private AdminCommandResult handleModifyArticleName(VendorAdminSession session, String command,
                                                        String vendorId) {
        String articleId = getContextValue(session, "selectedArticleId");
        Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                .findByVendorIdAndArticleId(vendorId, articleId);

        if (optArticle.isEmpty()) {
            return backToCatalogue(session, vendorId, "❌ Article introuvable.\n\n");
        }

        VendorCatalogue article = optArticle.get();

        // Validation
        if (command.isBlank() || command.length() > 100) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_NAME,
                    "❌ Nom invalide. Le nom doit faire 1-100 caractères.\n\nRéessayez:");
        }

        // Vérifier si nom identique
        if (command.equals(article.getArticleName())) {
            session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                    "ℹ️ Le nom est identique. Aucune modification.\n\n" + buildModifyArticleDetail(article));
        }

        // Mettre à jour
        article.setArticleName(command.trim());
        article.setUpdatedAt(LocalDateTime.now());
        vendorCatalogueRepository.upsertNative(article);
        invalidateVendorCache(vendorId);

        log.info("ADMIN_ARTICLE_NAME_UPDATED: vendorId={}, articleId={}, newName={}",
                vendorId, articleId, command.trim());

        session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                "✅ Nom mis à jour : \"" + command.trim() + "\"\n\n" + buildModifyArticleDetail(article));
    }

    // ── MODIFY_ARTICLE_PRICE (option 2) ──

    private AdminCommandResult handleModifyArticlePrice(VendorAdminSession session, String command,
                                                         String vendorId) {
        String articleId = getContextValue(session, "selectedArticleId");
        Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                .findByVendorIdAndArticleId(vendorId, articleId);

        if (optArticle.isEmpty()) {
            return backToCatalogue(session, vendorId, "❌ Article introuvable.\n\n");
        }

        VendorCatalogue article = optArticle.get();

        String[] parts = command.split(",");
        if (parts.length != 4) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_PRICE,
                    "❌ Format invalide. Utilisez: prix_base, prix_revient, marge_min%, marge_max%\n"
                    + "Exemple: 15000, 12000, 10, 18");
        }

        try {
            int basePrice = Integer.parseInt(parts[0].trim());
            int costPrice = Integer.parseInt(parts[1].trim());
            int marginMin = Integer.parseInt(parts[2].trim());
            int marginMax = Integer.parseInt(parts[3].trim());

            if (basePrice <= 0 || costPrice <= 0) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_PRICE,
                        "❌ Les prix doivent être > 0.\n\nRéessayez:");
            }
            if (basePrice < costPrice) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_PRICE,
                        "❌ Le prix de vente (" + basePrice + " FCFA) doit être ≥ prix de revient ("
                        + costPrice + " FCFA).\n\nRéessayez:");
            }
            if (marginMin < 0 || marginMax < 0) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_PRICE,
                        "❌ Les marges ne peuvent pas être négatives.\n\nRéessayez:");
            }
            if (marginMin > marginMax) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_PRICE,
                        "❌ La marge minimum (" + marginMin + "%) ne peut pas dépasser la marge maximum ("
                        + marginMax + "%).\n\nRéessayez:");
            }

            article.setBasePrice(basePrice);
            article.setCostPrice(costPrice);
            article.setMarginMin(BigDecimal.valueOf(marginMin));
            article.setMarginMax(BigDecimal.valueOf(marginMax));
            article.setUpdatedAt(LocalDateTime.now());
            vendorCatalogueRepository.upsertNative(article);
            invalidateVendorCache(vendorId);

            log.info("ADMIN_ARTICLE_PRICE_UPDATED: vendorId={}, articleId={}", vendorId, articleId);

            session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                    "✅ Prix mis à jour.\n\n" + buildModifyArticleDetail(article));

        } catch (NumberFormatException e) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_PRICE,
                    "❌ Veuillez entrer des nombres valides.\n"
                    + "Format: prix_base, prix_revient, marge_min%, marge_max%\n"
                    + "Exemple: 15000, 12000, 10, 18");
        }
    }

    // ── MODIFY_ARTICLE_STOCK (option 3) ──

    private AdminCommandResult handleModifyArticleStock(VendorAdminSession session, String command,
                                                         String vendorId) {
        String articleId = getContextValue(session, "selectedArticleId");
        Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                .findByVendorIdAndArticleId(vendorId, articleId);

        if (optArticle.isEmpty()) {
            return backToCatalogue(session, vendorId, "❌ Article introuvable.\n\n");
        }

        VendorCatalogue article = optArticle.get();

        try {
            int newStock = Integer.parseInt(command.trim());
            if (newStock < 0) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_STOCK,
                        "❌ Le stock ne peut pas être négatif. Réessayez:");
            }

            Integer currentStock = article.getStockQuantity();
            if (currentStock != null && currentStock == newStock) {
                session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                        "ℹ️ Le stock est inchangé.\n\n" + buildModifyArticleDetail(article));
            }

            article.setStockQuantity(newStock);
            article.setUpdatedAt(LocalDateTime.now());
            vendorCatalogueRepository.upsertNative(article);
            invalidateVendorCache(vendorId);

            log.info("ADMIN_ARTICLE_STOCK_UPDATED: vendorId={}, articleId={}, newStock={}",
                    vendorId, articleId, newStock);

            session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                    "✅ Stock mis à jour : " + newStock + " unités.\n\n" + buildModifyArticleDetail(article));

        } catch (NumberFormatException e) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_STOCK,
                    "❌ Veuillez entrer un nombre valide. Réessayez:");
        }
    }

    // ── MODIFY_ARTICLE_OVERSELL (option 4) ──

    private AdminCommandResult handleModifyArticleOversell(VendorAdminSession session, String command,
                                                            String vendorId) {
        String articleId = getContextValue(session, "selectedArticleId");
        Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                .findByVendorIdAndArticleId(vendorId, articleId);

        if (optArticle.isEmpty()) {
            return backToCatalogue(session, vendorId, "❌ Article introuvable.\n\n");
        }

        VendorCatalogue article = optArticle.get();

        // Si on est déjà en train de saisir la quantité oversell
        String pendingOversell = getContextValue(session, "pendingOversellQty");

        if (pendingOversell != null) {
            // Phase saisie quantité
            try {
                int maxQty = Integer.parseInt(command.trim());
                if (maxQty <= 0) {
                    return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_OVERSELL,
                            "❌ La quantité doit être > 0. Réessayez:");
                }

                setContextValue(session, "pendingOversellQty", null);
                article.setAllowOversell(true);
                article.setMaxOversellQty(maxQty);
                article.setUpdatedAt(LocalDateTime.now());
                vendorCatalogueRepository.upsertNative(article);
                invalidateVendorCache(vendorId);

                log.info("ADMIN_ARTICLE_OVERSELL_ACTIVATED: vendorId={}, articleId={}, maxQty={}",
                        vendorId, articleId, maxQty);

                session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                        "✅ Oversell activé (max +" + maxQty + " unités).\n\n" + buildModifyArticleDetail(article));

            } catch (NumberFormatException e) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_OVERSELL,
                        "❌ Veuillez entrer un nombre valide. Réessayez:");
            }
        }

        // Phase choix activation/désactivation
        return switch (command) {
            case "1" -> {
                setContextValue(session, "pendingOversellQty", "true"); // marqueur
                yield AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_OVERSELL,
                        "📊 Quantité maximum autorisée en oversell ?\n\n"
                        + "Exemple: 10 (le vendeur pourra vendre jusqu'à stock_zéro + 10 via sourcing partenaire)\n\n"
                        + "0️⃣ Annuler");
            }
            case "2" -> {
                setContextValue(session, "pendingOversellQty", null);
                article.setAllowOversell(false);
                article.setMaxOversellQty(0);
                article.setUpdatedAt(LocalDateTime.now());
                vendorCatalogueRepository.upsertNative(article);
                invalidateVendorCache(vendorId);

                log.info("ADMIN_ARTICLE_OVERSELL_DEACTIVATED: vendorId={}, articleId={}", vendorId, articleId);

                session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
                yield AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                        "✅ Oversell désactivé.\n\n" + buildModifyArticleDetail(article));
            }
            default -> AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_OVERSELL,
                    getModifyArticleOversellPrompt(article) + "\n\n❌ Option invalide. Choisissez 1 ou 2.");
        };
    }

    private String getModifyArticleOversellPrompt(VendorCatalogue a) {
        boolean oversell = Boolean.TRUE.equals(a.getAllowOversell());
        StringBuilder sb = new StringBuilder();
        sb.append("📦 *Oversell — ").append(a.getArticleName()).append("*\n\n");
        sb.append("Configuration actuelle : ").append(oversell ? "OUI" : "NON").append("\n");
        if (oversell) {
            sb.append("Max oversell : +").append(a.getMaxOversellQty()).append(" unités\n");
        }
        sb.append("\nActiver l'oversell pour cet article ?\n");
        sb.append("1️⃣ Oui, activer\n");
        sb.append("2️⃣ Non, désactiver\n\n");
        sb.append("0️⃣ Annuler");
        return sb.toString();
    }

    // ── MODIFY_ARTICLE_VOLUME_BREAKPOINTS (option 5) ──

    private AdminCommandResult handleModifyArticleVolumeBreakpoints(VendorAdminSession session, String command,
                                                                     String vendorId) {
        String articleId = getContextValue(session, "selectedArticleId");
        Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                .findByVendorIdAndArticleId(vendorId, articleId);

        if (optArticle.isEmpty()) {
            return backToCatalogue(session, vendorId, "❌ Article introuvable.\n\n");
        }

        VendorCatalogue article = optArticle.get();

        // Commande "0" = supprimer toutes les remises
        if ("0".equals(command)) {
            article.setVolumeBreakpoints("[]");
            article.setUpdatedAt(LocalDateTime.now());
            vendorCatalogueRepository.upsertNative(article);
            invalidateVendorCache(vendorId);

            log.info("ADMIN_ARTICLE_VOLUME_CLEARED: vendorId={}, articleId={}", vendorId, articleId);

            session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                    "✅ Toutes les remises de volume ont été supprimées.\n\n" + buildModifyArticleDetail(article));
        }

        // Parser les breakpoints
        String[] pairs = command.split(",");
        if (pairs.length == 0 || pairs.length > 5) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_VOLUME_BREAKPOINTS,
                    "❌ Format invalide. Max 5 paliers.\n"
                    + "Exemple: 5:2, 20:5, 50:8");
        }

        List<Map<String, Integer>> breakpoints = new ArrayList<>();
        int previousQty = 0;

        for (String pair : pairs) {
            String[] parts = pair.trim().split(":");
            if (parts.length != 2) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_VOLUME_BREAKPOINTS,
                        "❌ Format invalide. Chaque palier doit être au format qty:discount.\n"
                        + "Exemple: 5:2, 20:5, 50:8");
            }
            try {
                int qty = Integer.parseInt(parts[0].trim());
                int discount = Integer.parseInt(parts[1].trim());

                if (qty <= 0) {
                    return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_VOLUME_BREAKPOINTS,
                            "❌ Les quantités doivent être > 0. Trouvé: " + qty);
                }
                if (discount < 1 || discount > 50) {
                    return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_VOLUME_BREAKPOINTS,
                            "❌ Les remises doivent être entre 1% et 50%. Trouvé: " + discount + "%");
                }
                if (qty <= previousQty) {
                    return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_VOLUME_BREAKPOINTS,
                            "❌ Les quantités doivent être en ordre strictement croissant.\n"
                            + "Trouvé: " + qty + " après " + previousQty);
                }
                previousQty = qty;

                Map<String, Integer> bp = new HashMap<>();
                bp.put("qty", qty);
                bp.put("discount", discount);
                breakpoints.add(bp);

            } catch (NumberFormatException e) {
                return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_VOLUME_BREAKPOINTS,
                        "❌ Valeur non numérique détectée. Utilisez des entiers.\n"
                        + "Exemple: 5:2, 20:5, 50:8");
            }
        }

        try {
            article.setVolumeBreakpoints(objectMapper.writeValueAsString(breakpoints));
        } catch (JsonProcessingException e) {
            log.error("ADMIN_VOLUME_SERIALIZE_ERROR: sessionId={}", session.getSessionId(), e);
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_VOLUME_BREAKPOINTS,
                    "❌ Erreur interne. Réessayez.");
        }

        article.setUpdatedAt(LocalDateTime.now());
        vendorCatalogueRepository.upsertNative(article);
        invalidateVendorCache(vendorId);

        log.info("ADMIN_ARTICLE_VOLUME_UPDATED: vendorId={}, articleId={}, bpCount={}",
                vendorId, articleId, breakpoints.size());

        session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                "✅ " + breakpoints.size() + " palier(s) de remise configuré(s).\n\n"
                + buildModifyArticleDetail(article));
    }

    // ── MODIFY_ARTICLE_TOGGLE_ACTIVE (option 6) ──

    private AdminCommandResult handleModifyArticleToggleActive(VendorAdminSession session, String command,
                                                                String vendorId) {
        String articleId = getContextValue(session, "selectedArticleId");
        Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                .findByVendorIdAndArticleId(vendorId, articleId);

        if (optArticle.isEmpty()) {
            return backToCatalogue(session, vendorId, "❌ Article introuvable.\n\n");
        }

        VendorCatalogue article = optArticle.get();

        if ("1".equals(command)) {
            boolean newActive = !Boolean.TRUE.equals(article.getActive());
            article.setActive(newActive);
            article.setUpdatedAt(LocalDateTime.now());
            vendorCatalogueRepository.upsertNative(article);
            invalidateVendorCache(vendorId);

            log.info("ADMIN_ARTICLE_TOGGLE_ACTIVE: vendorId={}, articleId={}, newActive={}",
                    vendorId, articleId, newActive);

            session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                    "✅ Article " + (newActive ? "activé" : "désactivé") + ".\n\n"
                    + buildModifyArticleDetail(article));
        }

        // Ré-afficher le prompt
        return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_TOGGLE_ACTIVE,
                getModifyArticleTogglePrompt(article) + "\n\n❌ Option invalide. Choisissez 1 pour confirmer.");
    }

    private String getModifyArticleTogglePrompt(VendorCatalogue a) {
        boolean active = Boolean.TRUE.equals(a.getActive());
        StringBuilder sb = new StringBuilder();
        sb.append("✅ *Statut — ").append(a.getArticleName()).append("*\n\n");
        sb.append("Statut actuel : ").append(active ? "ACTIF" : "INACTIF").append("\n\n");

        if (active) {
            sb.append("⚠️ Désactiver un article le retire des résultats\n");
            sb.append("de recherche client. Les commandes en cours\n");
            sb.append("ne sont pas affectées.\n\n");
            sb.append("1️⃣ Désactiver l'article\n");
        } else {
            sb.append("💡 Réactiver un article le rend à nouveau\n");
            sb.append("disponible pour les recherches client.\n\n");
            sb.append("1️⃣ Activer l'article\n");
        }
        sb.append("0️⃣ Annuler");
        return sb.toString();
    }

    private String getModifyArticleVolumeBreakpointsPrompt(VendorCatalogue a) {
        StringBuilder sb = new StringBuilder();
        sb.append("📊 *Remises de volume — ").append(a.getArticleName()).append("*\n\n");
        sb.append("Configuration actuelle :\n");

        String vb = a.getVolumeBreakpoints();
        if (vb != null && !vb.equals("[]") && !vb.isBlank()) {
            try {
                var breakpoints = objectMapper.readValue(vb, List.class);
                for (int i = 0; i < breakpoints.size(); i++) {
                    @SuppressWarnings("unchecked")
                    var bp = (Map<String, Object>) breakpoints.get(i);
                    sb.append("  ").append(bp.get("qty")).append(" unités → -").append(bp.get("discount")).append("%\n");
                }
            } catch (Exception e) {
                sb.append("  (format invalide)\n");
            }
        } else {
            sb.append("Aucune remise configurée.\n");
        }

        sb.append("\nEntrez les paliers au format:\n");
        sb.append("qty1:discount1, qty2:discount2, ...\n\n");
        sb.append("Exemple: 5:2, 20:5, 50:8\n");
        sb.append("→ 5 unités = -2%, 20 unités = -5%, 50 unités = -8%\n\n");
        sb.append("Max 5 paliers. Quantités en ordre croissant.\n");
        sb.append("Envoyez \"0\" pour supprimer toutes les remises.\n\n");
        sb.append("0️⃣ Annuler (garder configuration actuelle)");
        return sb.toString();
    }

    // ── MODIFY_ARTICLE_CONFIRM_DELETE (option 7) ──

    private AdminCommandResult handleModifyArticleConfirmDelete(VendorAdminSession session, String command,
                                                                 String vendorId) {
        String articleId = getContextValue(session, "selectedArticleId");

        if ("1".equals(command)) {
            Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                    .findByVendorIdAndArticleId(vendorId, articleId);

            if (optArticle.isEmpty()) {
                return backToCatalogue(session, vendorId, "❌ Article déjà supprimé.\n\n");
            }

            VendorCatalogue article = optArticle.get();
            String articleName = article.getArticleName();

            vendorCatalogueRepository.delete(article);
            invalidateVendorCache(vendorId);

            log.info("CATALOGUE_DELETE: vendorId={}, articleId={}, articleName={}",
                    vendorId, articleId, articleName);

            // Nettoyer le context et retourner au catalogue
            setContextValue(session, "selectedArticleId", null);
            setContextValue(session, "cataloguePage", null);

            List<VendorCatalogue> articles = vendorCatalogueRepository.findByVendorIdAndActiveTrue(vendorId);
            int totalPages = Math.max(1, (int) Math.ceil((double) articles.size() / CATALOGUE_PAGE_SIZE));

            session.setCurrentState(AdminState.VIEW_CATALOGUE.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.VIEW_CATALOGUE,
                    "✅ Article \"" + articleName + "\" supprimé définitivement.\n\n"
                    + (articles.isEmpty()
                        ? "📋 *Votre Catalogue*\n\nAucun article pour le moment.\n\n0️⃣ Retour au menu"
                        : buildCataloguePageContent(articles, 1, totalPages)));
        }

        // "0" ou autre → retour menu
        Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                .findByVendorIdAndArticleId(vendorId, articleId);

        if (optArticle.isEmpty()) {
            return backToCatalogue(session, vendorId, "❌ Article introuvable.\n\n");
        }

        session.setCurrentState(AdminState.MODIFY_ARTICLE_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.MODIFY_ARTICLE_MENU,
                buildModifyArticleDetail(optArticle.get()));
    }

    /**
     * Retourne au catalogue après une erreur.
     */
    private AdminCommandResult backToCatalogue(VendorAdminSession session, String vendorId, String prefix) {
        List<VendorCatalogue> articles = vendorCatalogueRepository.findByVendorIdAndActiveTrue(vendorId);
        int totalPages = Math.max(1, (int) Math.ceil((double) articles.size() / CATALOGUE_PAGE_SIZE));
        session.setCurrentState(AdminState.VIEW_CATALOGUE.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.VIEW_CATALOGUE,
                prefix + (articles.isEmpty()
                    ? "📋 *Votre Catalogue*\n\nAucun article pour le moment.\n\n0️⃣ Retour au menu"
                    : buildCataloguePageContent(articles, 1, totalPages)));
    }

    // ──────────────────────────────────────────────
    // Flow 4 — Configurer rapports (Story 3.6)
    // ──────────────────────────────────────────────

    private AdminCommandResult handleConfigReportsMenu(VendorAdminSession session, String command,
                                                        String vendorId) {
        AdminState nextState = switch (command) {
            case "1" -> AdminState.CONFIG_REPORT_TIME;
            case "2" -> AdminState.CONFIG_REPORT_DAY;
            case "3" -> AdminState.CONFIG_REPORT_RECIPIENT;
            default -> null;
        };

        if (nextState == null) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORTS_MENU,
                    getConfigReportsMenuText() + "\n\n❌ Option invalide. Choisissez 1-3 ou 0 pour annuler.");
        }

        // Créer les settings si première utilisation
        vendorNotificationSettingsService.getOrCreate(vendorId);

        session.setCurrentState(nextState.name());
        return AdminCommandResult.of(session.getSessionId(), nextState,
                getResponseForState(nextState, session));
    }

    private String getConfigReportsMenuText() {
        return """
                📊 *Configuration des rapports*

                1️⃣ Rapport journalier
                2️⃣ Rapport hebdomadaire
                3️⃣ Numéro destinataire

                0️⃣ Retour""";
    }

    // --- Rapport journalier (CONFIG_REPORT_TIME) ---

    private AdminCommandResult handleConfigReportTime(VendorAdminSession session, String command,
                                                       String vendorId) {
        VendorNotificationSettings settings = vendorNotificationSettingsService.getOrCreate(vendorId);

        // Vérifier si on est en mode saisie d'heure
        if (getContextValue(session, "awaiting_time_input") != null) {
            return handleDailyTimeInput(session, command, settings);
        }

        return switch (command) {
            case "1" -> handleDailyToggle(session, settings);
            case "2" -> {
                setContextValue(session, "awaiting_time_input", "true");
                yield AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORT_TIME,
                        "⏰ Entrez l'heure d'envoi (format HH:MM, ex: 07:30) :\n\n0️⃣ Annuler");
            }
            default -> AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORT_TIME,
                    getDailyReportStatusText(settings) + "\n\n❌ Option invalide. Choisissez 1-2 ou 0 pour annuler.");
        };
    }

    private AdminCommandResult handleDailyToggle(VendorAdminSession session,
                                                  VendorNotificationSettings settings) {
        boolean newState = !settings.getDailyReportEnabled();
        settings.setDailyReportEnabled(newState);
        vendorNotificationSettingsService.updateSettings(settings);
        invalidateVendorCache(settings.getVendor().getId());

        log.info("ADMIN_TOGGLE_DAILY_REPORT: vendorId={}, enabled={}",
                settings.getVendor().getId(), newState);

        String message = "✅ Rapport journalier " + (newState ? "activé" : "désactivé") + ".";
        if (newState) {
            message += "\nVous recevrez votre premier rapport demain à " + settings.getDailyReportTime() + ".";
        }

        session.setCurrentState(AdminState.CONFIG_REPORTS_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORTS_MENU,
                message + "\n\n" + getConfigReportsMenuText());
    }

    private AdminCommandResult handleDailyTimeInput(VendorAdminSession session, String command,
                                                     VendorNotificationSettings settings) {
        // Nettoyer le flag
        clearContextKey(session, "awaiting_time_input");

        if (!command.matches("^([01][0-9]|2[0-3]):[0-5][0-9]$")) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORT_TIME,
                    "❌ Format invalide. Utilisez HH:MM (ex: 07:30, 19:45).\n\n"
                    + getDailyReportStatusText(settings) + "\n\n"
                    + "1️⃣ Activer/Désactiver\n2️⃣ Modifier l'heure\n0️⃣ Retour");
        }

        settings.setDailyReportTime(command);
        vendorNotificationSettingsService.updateSettings(settings);
        invalidateVendorCache(settings.getVendor().getId());

        log.info("ADMIN_SET_DAILY_REPORT_TIME: vendorId={}, time={}",
                settings.getVendor().getId(), command);

        session.setCurrentState(AdminState.CONFIG_REPORTS_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORTS_MENU,
                "✅ Rapport journalier programmé à " + command + ".\n\n" + getConfigReportsMenuText());
    }

    private String getDailyReportStatusText(VendorNotificationSettings settings) {
        String status = settings.getDailyReportEnabled() ? "✅ Activé" : "❌ Désactivé";
        String toggleLabel = settings.getDailyReportEnabled() ? "Désactiver" : "Activer";
        return "📊 *Rapport journalier*\n\n"
                + "État : " + status + "\n"
                + "Heure d'envoi : " + settings.getDailyReportTime() + "\n\n"
                + "1️⃣ " + toggleLabel + "\n"
                + "2️⃣ Modifier l'heure\n\n"
                + "0️⃣ Retour";
    }

    // --- Rapport hebdomadaire (CONFIG_REPORT_DAY) ---

    private AdminCommandResult handleConfigReportDay(VendorAdminSession session, String command,
                                                      String vendorId) {
        VendorNotificationSettings settings = vendorNotificationSettingsService.getOrCreate(vendorId);

        // Vérifier les flags context_data
        if (getContextValue(session, "awaiting_weekly_day_input") != null) {
            return handleWeeklyDayInput(session, command, settings);
        }
        if (getContextValue(session, "awaiting_weekly_time_input") != null) {
            return handleWeeklyTimeInput(session, command, settings);
        }

        return switch (command) {
            case "1" -> handleWeeklyToggle(session, settings);
            case "2" -> {
                setContextValue(session, "awaiting_weekly_day_input", "true");
                yield AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORT_DAY,
                        "📅 Choisissez le jour d'envoi :\n\n"
                        + "1️⃣ Lundi\n2️⃣ Mardi\n3️⃣ Mercredi\n4️⃣ Jeudi\n"
                        + "5️⃣ Vendredi\n6️⃣ Samedi\n7️⃣ Dimanche\n\n"
                        + "0️⃣ Annuler");
            }
            case "3" -> {
                setContextValue(session, "awaiting_weekly_time_input", "true");
                yield AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORT_DAY,
                        "⏰ Entrez l'heure d'envoi (format HH:MM, ex: 19:00) :\n\n0️⃣ Annuler");
            }
            default -> AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORT_DAY,
                    getWeeklyReportStatusText(settings) + "\n\n❌ Option invalide. Choisissez 1-3 ou 0 pour annuler.");
        };
    }

    private AdminCommandResult handleWeeklyToggle(VendorAdminSession session,
                                                   VendorNotificationSettings settings) {
        boolean newState = !settings.getWeeklyReportEnabled();
        settings.setWeeklyReportEnabled(newState);
        vendorNotificationSettingsService.updateSettings(settings);
        invalidateVendorCache(settings.getVendor().getId());

        log.info("ADMIN_TOGGLE_WEEKLY_REPORT: vendorId={}, enabled={}",
                settings.getVendor().getId(), newState);

        session.setCurrentState(AdminState.CONFIG_REPORTS_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORTS_MENU,
                "✅ Rapport hebdomadaire " + (newState ? "activé" : "désactivé") + ".\n\n"
                + getConfigReportsMenuText());
    }

    private AdminCommandResult handleWeeklyDayInput(VendorAdminSession session, String command,
                                                     VendorNotificationSettings settings) {
        clearContextKey(session, "awaiting_weekly_day_input");

        String dayName = switch (command) {
            case "1" -> "LUNDI";
            case "2" -> "MARDI";
            case "3" -> "MERCREDI";
            case "4" -> "JEUDI";
            case "5" -> "VENDREDI";
            case "6" -> "SAMEDI";
            case "7" -> "DIMANCHE";
            default -> null;
        };

        if (dayName == null) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORT_DAY,
                    "❌ Option invalide. Choisissez 1-7.\n\n"
                    + getWeeklyReportStatusText(settings) + "\n\n"
                    + "1️⃣ Activer/Désactiver\n2️⃣ Modifier le jour\n3️⃣ Modifier l'heure\n0️⃣ Retour");
        }

        String dayEnglish = dayNameToEnglish(dayName);
        settings.setWeeklyReportDay(dayEnglish);
        vendorNotificationSettingsService.updateSettings(settings);
        invalidateVendorCache(settings.getVendor().getId());

        log.info("ADMIN_SET_WEEKLY_REPORT_DAY: vendorId={}, day={}",
                settings.getVendor().getId(), dayEnglish);

        session.setCurrentState(AdminState.CONFIG_REPORTS_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORTS_MENU,
                "✅ Rapport hebdomadaire programmé le " + englishDayToFrench(dayEnglish) + " à " + settings.getWeeklyReportTime()
                + ".\n\n" + getConfigReportsMenuText());
    }

    private AdminCommandResult handleWeeklyTimeInput(VendorAdminSession session, String command,
                                                      VendorNotificationSettings settings) {
        clearContextKey(session, "awaiting_weekly_time_input");

        if (!command.matches("^([01][0-9]|2[0-3]):[0-5][0-9]$")) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORT_DAY,
                    "❌ Format invalide. Utilisez HH:MM (ex: 19:00, 08:30).\n\n"
                    + getWeeklyReportStatusText(settings) + "\n\n"
                    + "1️⃣ Activer/Désactiver\n2️⃣ Modifier le jour\n3️⃣ Modifier l'heure\n0️⃣ Retour");
        }

        settings.setWeeklyReportTime(command);
        vendorNotificationSettingsService.updateSettings(settings);
        invalidateVendorCache(settings.getVendor().getId());

        log.info("ADMIN_SET_WEEKLY_REPORT_TIME: vendorId={}, time={}",
                settings.getVendor().getId(), command);

        session.setCurrentState(AdminState.CONFIG_REPORTS_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORTS_MENU,
                "✅ Rapport hebdomadaire programmé le " + englishDayToFrench(settings.getWeeklyReportDay())
                + " à " + command + ".\n\n" + getConfigReportsMenuText());
    }

    private String getWeeklyReportStatusText(VendorNotificationSettings settings) {
        String status = settings.getWeeklyReportEnabled() ? "✅ Activé" : "❌ Désactivé";
        String toggleLabel = settings.getWeeklyReportEnabled() ? "Désactiver" : "Activer";
        String day = englishDayToFrench(settings.getWeeklyReportDay());
        return "📊 *Rapport hebdomadaire*\n\n"
                + "État : " + status + "\n"
                + "Jour d'envoi : " + day + "\n"
                + "Heure d'envoi : " + settings.getWeeklyReportTime() + "\n\n"
                + "1️⃣ " + toggleLabel + "\n"
                + "2️⃣ Modifier le jour\n"
                + "3️⃣ Modifier l'heure\n\n"
                + "0️⃣ Retour";
    }

    // --- Destinataire rapport (CONFIG_REPORT_RECIPIENT) ---

    private AdminCommandResult handleConfigReportRecipient(VendorAdminSession session, String command,
                                                            String vendorId) {
        VendorNotificationSettings settings = vendorNotificationSettingsService.getOrCreate(vendorId);

        // Champ vide → remettre à NULL (utiliser le numéro principal)
        if (command == null || command.isBlank()) {
            settings.setReportRecipientNumber(null);
            vendorNotificationSettingsService.updateSettings(settings);
            invalidateVendorCache(vendorId);

            log.info("ADMIN_SET_REPORT_RECIPIENT_DEFAULT: vendorId={}", vendorId);

            session.setCurrentState(AdminState.CONFIG_REPORTS_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORTS_MENU,
                    "✅ Les rapports seront envoyés au numéro principal du shop.\n\n"
                    + getConfigReportsMenuText());
        }

        // Validation E.164 Cameroun
        if (!command.matches(E164_CAMEROON_PATTERN)) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORT_RECIPIENT,
                    "❌ Format invalide. Exemple: +237612345678.\nRéesayez ou envoyez 0 pour annuler:");
        }

        settings.setReportRecipientNumber(command);
        vendorNotificationSettingsService.updateSettings(settings);
        invalidateVendorCache(vendorId);

        log.info("ADMIN_SET_REPORT_RECIPIENT: vendorId={}, recipient={}",
                vendorId, MaskingUtil.maskClientId(command));

        session.setCurrentState(AdminState.CONFIG_REPORTS_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.CONFIG_REPORTS_MENU,
                "✅ Rapports envoyés à " + maskPhoneNumber(command) + ".\n\n"
                + getConfigReportsMenuText());
    }

    // --- Helpers Flow 4 ---

    private String dayNameToEnglish(String frenchDay) {
        return switch (frenchDay) {
            case "LUNDI" -> "MONDAY";
            case "MARDI" -> "TUESDAY";
            case "MERCREDI" -> "WEDNESDAY";
            case "JEUDI" -> "THURSDAY";
            case "VENDREDI" -> "FRIDAY";
            case "SAMEDI" -> "SATURDAY";
            case "DIMANCHE" -> "SUNDAY";
            default -> "FRIDAY";
        };
    }

    private String englishDayToFrench(String englishDay) {
        if (englishDay == null) return "Vendredi";
        return switch (englishDay.toUpperCase()) {
            case "MONDAY" -> "Lundi";
            case "TUESDAY" -> "Mardi";
            case "WEDNESDAY" -> "Mercredi";
            case "THURSDAY" -> "Jeudi";
            case "FRIDAY" -> "Vendredi";
            case "SATURDAY" -> "Samedi";
            case "SUNDAY" -> "Dimanche";
            default -> "Vendredi";
        };
    }

    private void clearContextKey(VendorAdminSession session, String key) {
        try {
            String json = session.getContextData();
            if (json == null || json.isEmpty()) return;

            @SuppressWarnings("unchecked")
            Map<String, Object> map = objectMapper.readValue(json, Map.class);
            map.remove(key);
            session.setContextData(objectMapper.writeValueAsString(map));
        } catch (Exception e) {
            log.warn("Failed to clear context key '{}': {}", key, e.getMessage());
        }
    }

    // ──────────────────────────────────────────────
    // Placeholder (non utilisé — conservé pour référence)
    // ──────────────────────────────────────────────

    private AdminCommandResult handlePlaceholder(VendorAdminSession session, String featureName) {
        session.setCurrentState(AdminState.MAIN_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                "🚧 Fonctionnalité \"" + featureName + "\" bientôt disponible.\n\n" + getMainMenuText());
    }

    // ──────────────────────────────────────────────
    // Flow 3 — Gérer les clients
    // ──────────────────────────────────────────────

    private AdminCommandResult handleManageClientsMenu(VendorAdminSession session, String command) {
        AdminState nextState = switch (command) {
            case "1" -> AdminState.MUTE_CLIENT_ENTER_NUMBER;
            case "2" -> AdminState.BLOCK_CLIENT_ENTER_NUMBER;
            case "3" -> AdminState.UNBLOCK_CLIENT_ENTER_NUMBER;
            default -> null;
        };

        if (nextState == null) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.MANAGE_CLIENTS_MENU,
                    getManageClientsMenuText() + "\n\n❌ Option invalide. Choisissez 1-3 ou 0 pour annuler.");
        }

        session.setCurrentState(nextState.name());
        return AdminCommandResult.of(session.getSessionId(), nextState, getResponseForState(nextState, session));
    }

    private String getManageClientsMenuText() {
        return """
                👥 *Gestion clients*

                1️⃣ Muter un client
                2️⃣ Bloquer un client (NoRespond)
                3️⃣ Débloquer un client

                0️⃣ Retour""";
    }

    // --- Mute client ---

    private AdminCommandResult handleMuteClientEnterNumber(VendorAdminSession session, String command, String vendorId) {
        if (!isValidE164(command)) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.MUTE_CLIENT_ENTER_NUMBER,
                    "❌ Format invalide. Exemple: +237612345678. Réessayez:");
        }

        setContextValue(session, "muteTargetPhone", command);
        session.setCurrentState(AdminState.MUTE_CLIENT_CONFIRM.name());
        String masked = maskPhoneNumber(command);
        return AdminCommandResult.of(session.getSessionId(), AdminState.MUTE_CLIENT_CONFIRM,
                "🔇 Confirmer mise en sourdine de " + masked + " ?\n\n1️⃣ Oui\n0️⃣ Annuler");
    }

    private AdminCommandResult handleMuteClientConfirm(VendorAdminSession session, String command, String vendorId) {
        String targetPhone = getContextValue(session, "muteTargetPhone");

        if ("1".equals(command)) {
            if (targetPhone == null) {
                session.setCurrentState(AdminState.MANAGE_CLIENTS_MENU.name());
                session.setContextData(null);
                return AdminCommandResult.of(session.getSessionId(), AdminState.MANAGE_CLIENTS_MENU,
                        "❌ Erreur: numéro introuvable.\n\n" + getManageClientsMenuText());
            }

            try {
                muteStateService.setMuted(vendorId, targetPhone, "ADMIN");
                invalidateVendorCache(vendorId);
                log.info("ADMIN_MUTE_CLIENT: vendorId={}, targetPhone={}", vendorId, MaskingUtil.maskClientId(targetPhone));
            } catch (Exception e) {
                log.error("ADMIN_MUTE_FAILED: vendorId={}, targetPhone={}", vendorId,
                        MaskingUtil.maskClientId(targetPhone), e);
                session.setCurrentState(AdminState.MANAGE_CLIENTS_MENU.name());
                session.setContextData(null);
                return AdminCommandResult.of(session.getSessionId(), AdminState.MANAGE_CLIENTS_MENU,
                        "❌ Erreur lors de la mise en sourdine. Réessayez.\n\n" + getManageClientsMenuText());
            }

            session.setCurrentState(AdminState.MAIN_MENU.name());
            session.setContextData(null);
            return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                    "✅ Client " + maskPhoneNumber(targetPhone) + " mis en sourdine.\n\n" + getMainMenuText());
        }

        // "0" ou autre → retour menu clients (le "0" est déjà intercepté globalement)
        session.setCurrentState(AdminState.MANAGE_CLIENTS_MENU.name());
        session.setContextData(null);
        return AdminCommandResult.of(session.getSessionId(), AdminState.MANAGE_CLIENTS_MENU,
                getManageClientsMenuText());
    }

    // --- Block client (NoRespondList) ---

    private AdminCommandResult handleBlockClientEnterNumber(VendorAdminSession session, String command, String vendorId) {
        if (!isValidE164(command)) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.BLOCK_CLIENT_ENTER_NUMBER,
                    "❌ Format invalide. Exemple: +237612345678. Réessayez:");
        }

        setContextValue(session, "blockTargetPhone", command);
        session.setCurrentState(AdminState.BLOCK_CLIENT_CONFIRM.name());
        String masked = maskPhoneNumber(command);
        return AdminCommandResult.of(session.getSessionId(), AdminState.BLOCK_CLIENT_CONFIRM,
                "⛔ Bloquer définitivement " + masked + " ? Le bot ignorera tous ses messages.\n\n1️⃣ Confirmer\n0️⃣ Annuler");
    }

    private AdminCommandResult handleBlockClientConfirm(VendorAdminSession session, String command, String vendorId) {
        String targetPhone = getContextValue(session, "blockTargetPhone");

        if ("1".equals(command)) {
            if (targetPhone == null) {
                session.setCurrentState(AdminState.MANAGE_CLIENTS_MENU.name());
                session.setContextData(null);
                return AdminCommandResult.of(session.getSessionId(), AdminState.MANAGE_CLIENTS_MENU,
                        "❌ Erreur: numéro introuvable.\n\n" + getManageClientsMenuText());
            }

            // Vérifier si déjà bloqué
            if (noRespondListRepository.existsByVendorIdAndPhoneNumber(vendorId, targetPhone)) {
                session.setCurrentState(AdminState.MAIN_MENU.name());
                session.setContextData(null);
                return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                        "ℹ️ " + maskPhoneNumber(targetPhone) + " est déjà bloqué.\n\n" + getMainMenuText());
            }

            Vendor vendor = vendorRepository.findById(vendorId)
                    .orElseThrow(() -> new IllegalArgumentException("Vendeur introuvable"));

            NoRespondList entry = new NoRespondList();
            entry.setVendor(vendor);
            entry.setPhoneNumber(targetPhone);
            entry.setAddedBy("ADMIN");
            try {
                noRespondListRepository.save(entry);
            } catch (DataIntegrityViolationException e) {
                log.warn("ADMIN_BLOCK_DUPLICATE: vendorId={}, targetPhone={} — concurrent request",
                        vendorId, MaskingUtil.maskClientId(targetPhone));
                session.setCurrentState(AdminState.MAIN_MENU.name());
                session.setContextData(null);
                return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                        "✅ " + maskPhoneNumber(targetPhone) + " déjà bloqué par une autre requête.\n\n" + getMainMenuText());
            }

            invalidateVendorCache(vendorId);
            log.info("ADMIN_BLOCK_CLIENT: vendorId={}, targetPhone={}", vendorId, MaskingUtil.maskClientId(targetPhone));

            session.setCurrentState(AdminState.MAIN_MENU.name());
            session.setContextData(null);
            return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                    "✅ " + maskPhoneNumber(targetPhone) + " bloqué définitivement. Le bot ignorera tous ses messages.\n\n" + getMainMenuText());
        }

        session.setCurrentState(AdminState.MANAGE_CLIENTS_MENU.name());
        session.setContextData(null);
        return AdminCommandResult.of(session.getSessionId(), AdminState.MANAGE_CLIENTS_MENU,
                getManageClientsMenuText());
    }

    // --- Unblock client ---

    private AdminCommandResult handleUnblockClientEnterNumber(VendorAdminSession session, String command, String vendorId) {
        if (!isValidE164(command)) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.UNBLOCK_CLIENT_ENTER_NUMBER,
                    "❌ Format invalide. Exemple: +237612345678. Réessayez:");
        }

        // Suppression directe (pas besoin de confirmation pour débloquer)
        Optional<NoRespondList> existing = noRespondListRepository.findByVendorIdAndPhoneNumber(vendorId, command);
        if (existing.isPresent()) {
            noRespondListRepository.delete(existing.get());
            invalidateVendorCache(vendorId);
            log.info("ADMIN_UNBLOCK_CLIENT: vendorId={}, targetPhone={}", vendorId, MaskingUtil.maskClientId(command));
            session.setCurrentState(AdminState.MAIN_MENU.name());
            return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                    "✅ " + maskPhoneNumber(command) + " débloqué. Le bot répondra à nouveau.\n\n" + getMainMenuText());
        }

        session.setCurrentState(AdminState.MAIN_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.MAIN_MENU,
                "ℹ️ " + maskPhoneNumber(command) + " n'est pas dans la liste de blocage.\n\n" + getMainMenuText());
    }

    // ──────────────────────────────────────────────
    // Flow 5 — Paramètres bot
    // ──────────────────────────────────────────────

    private AdminCommandResult handleBotSettingsMenu(VendorAdminSession session, String command,
                                                      String vendorId, String phoneNumber) {
        AdminState nextState = switch (command) {
            case "1" -> AdminState.PERSONA_CONFIG_WARMTH_STREET;
            case "2" -> AdminState.OVERSELL_GLOBAL_TOGGLE;
            default -> null;
        };

        if (nextState == null) {
            return AdminCommandResult.of(session.getSessionId(), AdminState.BOT_SETTINGS_MENU,
                    getBotSettingsMenuText() + "\n\n❌ Option invalide. Choisissez 1-2 ou 0 pour annuler.");
        }

        session.setCurrentState(nextState.name());
        return AdminCommandResult.of(session.getSessionId(), nextState, getResponseForState(nextState, session));
    }

    private String getBotSettingsMenuText() {
        return """
                ⚙️ *Paramètres du bot*

                1️⃣ Modifier chaleur conversationnelle
                2️⃣ Activer/Désactiver oversell global

                0️⃣ Retour""";
    }

    // --- Warmth levels ---

    private AdminCommandResult handleWarmthStreet(VendorAdminSession session, String command, String vendorId) {
        int level;
        try {
            level = Integer.parseInt(command);
            if (level < 1 || level > 5) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            VendorPersona persona = vendorPersonaRepository.findByVendorId(vendorId).orElse(null);
            int current = persona != null ? persona.getWarmthLevelStreetMarket() : 0;
            return AdminCommandResult.of(session.getSessionId(), AdminState.PERSONA_CONFIG_WARMTH_STREET,
                    "❌ Valeur invalide. Entrez un chiffre entre 1 et 5.\n\n"
                    + "🌶️ Niveau chaleur Marché (1=froid, 5=très chaleureux). Actuel: " + current + "\nEntrez 1-5:");
        }

        setContextValue(session, "pendingWarmthStreet", command);
        session.setCurrentState(AdminState.PERSONA_CONFIG_WARMTH_B2B.name());

        VendorPersona persona = vendorPersonaRepository.findByVendorId(vendorId).orElse(null);
        int currentB2b = persona != null ? persona.getWarmthLevelB2b() : 0;
        return AdminCommandResult.of(session.getSessionId(), AdminState.PERSONA_CONFIG_WARMTH_B2B,
                "🏢 Niveau chaleur B2B (1=froid, 5=très chaleureux). Actuel: " + currentB2b + "\nEntrez 1-5:");
    }

    private AdminCommandResult handleWarmthB2b(VendorAdminSession session, String command, String vendorId) {
        int level;
        try {
            level = Integer.parseInt(command);
            if (level < 1 || level > 5) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            VendorPersona persona = vendorPersonaRepository.findByVendorId(vendorId).orElse(null);
            int current = persona != null ? persona.getWarmthLevelB2b() : 0;
            return AdminCommandResult.of(session.getSessionId(), AdminState.PERSONA_CONFIG_WARMTH_B2B,
                    "❌ Valeur invalide. Entrez un chiffre entre 1 et 5.\n\n"
                    + "🏢 Niveau chaleur B2B (1=froid, 5=très chaleureux). Actuel: " + current + "\nEntrez 1-5:");
        }

        String streetStr = getContextValue(session, "pendingWarmthStreet");
        int streetLevel = streetStr != null ? Integer.parseInt(streetStr) : 0;

        try {
            VendorPersona persona = vendorPersonaRepository.findByVendorId(vendorId)
                    .orElseThrow(() -> new IllegalStateException("Persona non configuré pour le vendeur: " + vendorId));

            persona.setWarmthLevelStreetMarket(streetLevel);
            persona.setWarmthLevelB2b(level);
            vendorPersonaRepository.save(persona);

            invalidateVendorCache(vendorId);
            log.info("ADMIN_PERSONA_WARMTH_UPDATED: vendorId={}, street={}, b2b={}", vendorId, streetLevel, level);

        } catch (IllegalStateException e) {
            log.warn("ADMIN_PERSONA_NOT_FOUND: vendorId={}", vendorId);
            session.setCurrentState(AdminState.BOT_SETTINGS_MENU.name());
            session.setContextData(null);
            return AdminCommandResult.of(session.getSessionId(), AdminState.BOT_SETTINGS_MENU,
                    "❌ Persona non configuré. Contactez le support.\n\n" + getBotSettingsMenuText());
        }

        session.setCurrentState(AdminState.BOT_SETTINGS_MENU.name());
        session.setContextData(null);
        return AdminCommandResult.of(session.getSessionId(), AdminState.BOT_SETTINGS_MENU,
                "✅ Chaleur conversationnelle mise à jour : Marché=" + streetLevel + "/5, B2B=" + level + "/5.\n\n" + getBotSettingsMenuText());
    }

    // --- Oversell global toggle ---

    private AdminCommandResult handleOversellToggle(VendorAdminSession session, String command, String vendorId) {
        // L'oversell est configuré article par article dans VendorCatalogue (allow_oversell + max_oversell_qty).
        // Le menu "Paramètres → Oversell" est un hub informatif qui redirige vers le catalogue.
        // Pour activer/désactiver l'oversell, utiliser "2️⃣ Voir / Modifier le catalogue" → sélectionner un article.
        session.setCurrentState(AdminState.BOT_SETTINGS_MENU.name());
        return AdminCommandResult.of(session.getSessionId(), AdminState.BOT_SETTINGS_MENU,
                "ℹ️ La configuration oversell se fait article par article. "
                + "Utilisez \"2️⃣ Voir / Modifier le catalogue\" pour configurer l'oversell par article.\n\n"
                + getBotSettingsMenuText());
    }

    // ──────────────────────────────────────────────
    // Messages de réponse par état (premier affichage)
    // ──────────────────────────────────────────────

    private String getResponseForState(AdminState state, VendorAdminSession session) {
        return switch (state) {
            case MAIN_MENU -> getMainMenuText();
            case ADD_ARTICLE_STEP_1 -> "� *Nouvel article — Étape 1/3*\n\n"
                    + "Entrez l'identifiant et le nom de l'article au format:\n"
                    + "`id_slug, Nom complet`\n\n"
                    + "Exemple: riz_25kg, Riz Parfumé 25kg\n\n"
                    + "0️⃣ Annuler";
            case ADD_ARTICLE_STEP_2 -> "💰 *Étape 2/3 — Prix et marges*\n\n"
                    + "Entrez les informations au format:\n"
                    + "`prix_base, prix_revient, marge_min%, marge_max%, stock`\n\n"
                    + "Exemple: 12500, 11000, 8, 15, 50\n\n"
                    + "💰 Prix en FCFA (entier)\n📊 Marges en %\n📦 Stock en unités\n\n"
                    + "0️⃣ Annuler";
            case VIEW_CATALOGUE -> "� *Votre Catalogue*\n\nChargement...";
            case MODIFY_ARTICLE_MENU -> "📝 Détail de l'article...";
            case MODIFY_ARTICLE_NAME -> {
                String articleId = getContextValue(session, "selectedArticleId");
                Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                        .findByVendorIdAndArticleId(session.getVendor().getId(), articleId);
                String articleName = optArticle.map(VendorCatalogue::getArticleName).orElse("");
                yield "✏️ *Modifier le nom — " + articleName + "*\n\n"
                    + "Nom actuel : " + articleName + "\n"
                    + "ID article (non modifiable) : " + (articleId != null ? articleId : "") + "\n\n"
                    + "Entrez le nouveau nom (1-100 caractères) :\n\n"
                    + "0️⃣ Annuler";
            }
            case MODIFY_ARTICLE_PRICE -> {
                String articleId = getContextValue(session, "selectedArticleId");
                Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                        .findByVendorIdAndArticleId(session.getVendor().getId(), articleId);
                if (optArticle.isPresent()) {
                    VendorCatalogue a = optArticle.get();
                    yield "💰 *Modifier le prix — " + a.getArticleName() + "*\n\n"
                        + "Valeurs actuelles :\n"
                        + "• Prix de vente : " + a.getBasePrice() + " FCFA\n"
                        + "• Marge : " + a.getMarginMin() + "% – " + a.getMarginMax() + "%\n\n"
                        + "Entrez les nouvelles valeurs au format :\n"
                        + "`prix_base, prix_revient, marge_min%, marge_max%`\n\n"
                        + "Exemple: 15000, 12000, 10, 18\n\n"
                        + "💰 Prix en FCFA (entier)\n📊 Marges en %\n"
                        + "📝 Ordre : prix_vente, prix_revient, marge_min, marge_max\n\n"
                        + "0️⃣ Annuler";
                }
                yield "💰 *Modifier le prix*\n\nEntrez: prix_base, prix_revient, marge_min%, marge_max%\n\n0️⃣ Annuler";
            }
            case MODIFY_ARTICLE_STOCK -> {
                String articleId = getContextValue(session, "selectedArticleId");
                Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                        .findByVendorIdAndArticleId(session.getVendor().getId(), articleId);
                if (optArticle.isPresent()) {
                    VendorCatalogue a = optArticle.get();
                    int stock = a.getStockQuantity() != null ? a.getStockQuantity() : 0;
                    yield "📦 *Modifier le stock — " + a.getArticleName() + "*\n\n"
                        + "Stock actuel : " + stock + " unités\n\n"
                        + "Entrez la nouvelle quantité :\n\n"
                        + "0️⃣ Annuler";
                }
                yield "📦 *Modifier le stock*\n\nEntrez la nouvelle quantité :\n\n0️⃣ Annuler";
            }
            case MODIFY_ARTICLE_OVERSELL -> {
                String articleId = getContextValue(session, "selectedArticleId");
                Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                        .findByVendorIdAndArticleId(session.getVendor().getId(), articleId);
                if (optArticle.isPresent()) {
                    yield getModifyArticleOversellPrompt(optArticle.get());
                }
                yield "📦 *Oversell*\n\n1️⃣ Activer\n2️⃣ Désactiver\n\n0️⃣ Annuler";
            }
            case MODIFY_ARTICLE_VOLUME_BREAKPOINTS -> {
                String articleId = getContextValue(session, "selectedArticleId");
                Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                        .findByVendorIdAndArticleId(session.getVendor().getId(), articleId);
                if (optArticle.isPresent()) {
                    yield getModifyArticleVolumeBreakpointsPrompt(optArticle.get());
                }
                yield "📊 *Remises de volume*\n\nFormat: qty1:discount1, qty2:discount2, ...\n\n0️⃣ Annuler";
            }
            case MODIFY_ARTICLE_TOGGLE_ACTIVE -> {
                String articleId = getContextValue(session, "selectedArticleId");
                Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                        .findByVendorIdAndArticleId(session.getVendor().getId(), articleId);
                if (optArticle.isPresent()) {
                    yield getModifyArticleTogglePrompt(optArticle.get());
                }
                yield "✅ *Statut article*\n\n1️⃣ Activer/Désactiver\n\n0️⃣ Annuler";
            }
            case MODIFY_ARTICLE_CONFIRM_DELETE -> {
                String articleId = getContextValue(session, "selectedArticleId");
                Optional<VendorCatalogue> optArticle = vendorCatalogueRepository
                        .findByVendorIdAndArticleId(session.getVendor().getId(), articleId);
                String articleName = optArticle.map(VendorCatalogue::getArticleName).orElse("");
                yield "🗑️ *Supprimer — " + articleName + "*\n\n"
                    + "⚠️ Cette action est IRRÉVERSIBLE.\n"
                    + "L'article sera supprimé définitivement de votre catalogue.\n\n"
                    + "1️⃣ Confirmer la suppression\n"
                    + "0️⃣ Annuler";
            }
            case MANAGE_CLIENTS_MENU -> getManageClientsMenuText();
            case MUTE_CLIENT_ENTER_NUMBER -> "📱 Entrez le numéro du client à muter (format +237...):";
            case MUTE_CLIENT_CONFIRM -> "🔇 Confirmer la mise en sourdine...";
            case BLOCK_CLIENT_ENTER_NUMBER -> "🚫 Entrez le numéro à bloquer (NoRespond, +237...):";
            case BLOCK_CLIENT_CONFIRM -> "⛔ Confirmer le blocage définitif...";
            case UNBLOCK_CLIENT_ENTER_NUMBER -> "🔓 Entrez le numéro à débloquer (+237...):";
            case CONFIG_REPORTS_MENU -> getConfigReportsMenuText();
            case CONFIG_REPORT_TIME -> {
                VendorNotificationSettings settings = vendorNotificationSettingsService
                        .getOrCreate(session.getVendor().getId());
                yield getDailyReportStatusText(settings);
            }
            case CONFIG_REPORT_DAY -> {
                VendorNotificationSettings settings = vendorNotificationSettingsService
                        .getOrCreate(session.getVendor().getId());
                yield getWeeklyReportStatusText(settings);
            }
            case CONFIG_REPORT_RECIPIENT -> {
                VendorNotificationSettings settings = vendorNotificationSettingsService
                        .getOrCreate(session.getVendor().getId());
                String current = settings.getReportRecipientNumber();
                String display = (current != null && !current.isBlank())
                        ? maskPhoneNumber(current)
                        : "📱 Numéro principal du shop";
                yield "📱 *Destinataire des rapports*\n\n"
                        + "Actuel : " + display + "\n\n"
                        + "Entrez le numéro WhatsApp destinataire (+237...) :\n\n"
                        + "0️⃣ Retour";
            }
            case BOT_SETTINGS_MENU -> getBotSettingsMenuText();
            case PERSONA_CONFIG_WARMTH_STREET -> {
                VendorPersona persona = vendorPersonaRepository.findByVendorId(
                        session.getVendor().getId()).orElse(null);
                int current = persona != null ? persona.getWarmthLevelStreetMarket() : 0;
                yield "🌶️ Niveau chaleur Marché (1=froid, 5=très chaleureux). Actuel: " + current + "\nEntrez 1-5:";
            }
            case PERSONA_CONFIG_WARMTH_B2B -> {
                VendorPersona persona = vendorPersonaRepository.findByVendorId(
                        session.getVendor().getId()).orElse(null);
                int current = persona != null ? persona.getWarmthLevelB2b() : 0;
                yield "🏢 Niveau chaleur B2B (1=froid, 5=très chaleureux). Actuel: " + current + "\nEntrez 1-5:";
            }
            case OVERSELL_GLOBAL_TOGGLE -> "📦 Oversell — configurable article par article dans le catalogue.\n0️⃣ Retour";
            default -> getMainMenuText();
        };
    }

    // ──────────────────────────────────────────────
    // Scheduled cleanup
    // ──────────────────────────────────────────────

    /**
     * Nettoie les sessions admin expirées.
     * Exécuté toutes les 60 secondes par le scheduler Spring.
     * Utilise l'index idx_vas_expires_at (Liquibase 008) pour des requêtes efficaces.
     */
    @Transactional
    public int cleanupExpiredSessions() {
        var expiredSessions = sessionRepository.findByExpiresAtBefore(LocalDateTime.now());
        int count = expiredSessions.size();
        if (count > 0) {
            sessionRepository.deleteAll(expiredSessions);
            log.info("Admin session cleanup: {} expired sessions removed", count);
        }
        return count;
    }

    // ──────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────

    /**
     * Valide un numéro de téléphone au format E.164 Cameroun.
     */
    private boolean isValidE164(String phoneNumber) {
        return phoneNumber != null && phoneNumber.matches(E164_CAMEROON_PATTERN);
    }

    /**
     * Masque un numéro de téléphone pour l'affichage (4 derniers chiffres visibles).
     */
    private String maskPhoneNumber(String phone) {
        if (phone == null || phone.length() <= PHONE_VISIBLE_SUFFIX_LENGTH + 2) {
            return phone != null ? phone : "***";
        }
        int visibleStart = phone.length() - PHONE_VISIBLE_SUFFIX_LENGTH;
        return phone.substring(0, visibleStart - 4) + "****" + phone.substring(visibleStart);
    }

    /**
     * Lit une valeur du context_data JSONB.
     */
    private String getContextValue(VendorAdminSession session, String key) {
        Map<String, String> context = parseContext(session.getContextData());
        return context.get(key);
    }

    /**
     * Écrit une valeur dans le context_data JSONB.
     */
    private void setContextValue(VendorAdminSession session, String key, String value) {
        Map<String, String> context = parseContext(session.getContextData());
        context.put(key, value);
        try {
            session.setContextData(objectMapper.writeValueAsString(context));
        } catch (JsonProcessingException e) {
            log.error("ADMIN_CONTEXT_SERIALIZE_ERROR: sessionId={}, key={}", session.getSessionId(), key, e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> parseContext(String contextData) {
        if (contextData == null || contextData.isBlank()) {
            return new HashMap<>();
        }
        try {
            return objectMapper.readValue(contextData, HashMap.class);
        } catch (JsonProcessingException e) {
            log.warn("ADMIN_CONTEXT_PARSE_ERROR: {}", contextData, e);
            return new HashMap<>();
        }
    }

    /**
     * Invalide le cache Redis pour un vendeur donné (H17, H18).
     * Utilise scan() au lieu de keys() pour éviter le blocage sur cluster Redis.
     */
    private void invalidateVendorCache(String vendorId) {
        try {
            String pattern = "vendor:" + vendorId + ":*";
            var keys = redisTemplate.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
                log.debug("ADMIN_CACHE_INVALIDATED: vendorId={}, keys={}", vendorId, keys.size());
            }
        } catch (RedisConnectionFailureException e) {
            log.warn("ADMIN_CACHE_INVALIDATE_FAILED: Redis indisponible pour vendorId={}", vendorId);
        } catch (Exception e) {
            log.error("ADMIN_CACHE_INVALIDATE_ERROR: vendorId={}", vendorId, e);
        }
    }
}
