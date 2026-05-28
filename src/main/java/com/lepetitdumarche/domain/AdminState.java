package com.lepetitdumarche.domain;

/**
 * AdminState — États de la machine d'états conversationnelle WhatsApp admin (ARCH-14, FR-20).
 *
 * Définit tous les états possibles de la session admin vendeur.
 * Tous les états sont implémentés (Story 3.6 a complété le Flow 4).
 */
public enum AdminState {

    // ── Racine ──
    MAIN_MENU,

    // ── Flow 1: Enregistrer article (Story 3.3) ──
    ADD_ARTICLE_STEP_1,
    ADD_ARTICLE_STEP_2,
    ADD_ARTICLE_STEP_3,
    ADD_ARTICLE_DUPLICATE_CONFIRM,
    ADD_ARTICLE_OVERSELL_QTY,
    ADD_ARTICLE_VOLUME_BREAKPOINTS,

    // ── Flow 2: Voir/modifier catalogue (Story 3.4) ──
    VIEW_CATALOGUE,
    MODIFY_ARTICLE_MENU,
    MODIFY_ARTICLE_NAME,
    MODIFY_ARTICLE_PRICE,
    MODIFY_ARTICLE_STOCK,
    MODIFY_ARTICLE_OVERSELL,
    MODIFY_ARTICLE_VOLUME_BREAKPOINTS,
    MODIFY_ARTICLE_TOGGLE_ACTIVE,
    MODIFY_ARTICLE_CONFIRM_DELETE,

    // ── Flow 3: Gérer clients (implémenté dans cette story) ──
    MANAGE_CLIENTS_MENU,
    MUTE_CLIENT_ENTER_NUMBER,
    MUTE_CLIENT_CONFIRM,
    BLOCK_CLIENT_ENTER_NUMBER,
    BLOCK_CLIENT_CONFIRM,
    UNBLOCK_CLIENT_ENTER_NUMBER,

    // ── Flow 4: Configurer rapports (Story 3.6) ──
    CONFIG_REPORTS_MENU,
    CONFIG_REPORT_TIME,
    CONFIG_REPORT_DAY,
    CONFIG_REPORT_RECIPIENT,

    // ── Flow 5: Paramètres bot (implémenté partiellement dans cette story) ──
    BOT_SETTINGS_MENU,
    PERSONA_CONFIG_WARMTH_STREET,
    PERSONA_CONFIG_WARMTH_B2B,
    OVERSELL_GLOBAL_TOGGLE,

    // ── Transversal ──
    SESSION_EXPIRED;

    /**
     * Vérifie si l'état est un état terminal (session terminée).
     */
    public boolean isTerminal() {
        return this == SESSION_EXPIRED;
    }

    /**
     * Vérifie si l'état est un placeholder (tous les états sont maintenant implémentés — Story 3.6).
     */
    public boolean isPlaceholder() {
        return false; // Tous les états sont maintenant implémentés
    }
}
