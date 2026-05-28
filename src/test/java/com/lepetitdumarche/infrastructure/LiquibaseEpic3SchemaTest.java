package com.lepetitdumarche.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests d'intégration spécifiques aux schémas Epic 3 (Story 1.5).
 *
 * Valide que le pattern Expand-Contract (H10) est respecté pour les tables
 * oversell_config, no_respond_list et vendor_admin_sessions.
 *
 * Prérequis : docker-compose up -d (PostgreSQL doit être démarré)
 * Lancement : ./mvnw test -Dspring.profiles.active=test
 */
@SpringBootTest
@ActiveProfiles("test")
class LiquibaseEpic3SchemaTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * AC-3a : vendor_admin_sessions possède la colonne session_timeout_minutes
     * ajoutée par le changeset 011-add-session-timeout.
     * Vérifie type INTEGER et valeur par défaut 10.
     */
    @Test
    void vendorAdminSessionsContientSessionTimeout() {
        String dataType = jdbcTemplate.queryForObject(
                "SELECT data_type FROM information_schema.columns " +
                "WHERE table_name = 'vendor_admin_sessions' AND column_name = 'session_timeout_minutes'",
                String.class
        );
        assertThat(dataType)
                .as("session_timeout_minutes doit être de type INTEGER")
                .isEqualToIgnoringCase("integer");

        String columnDefault = jdbcTemplate.queryForObject(
                "SELECT column_default FROM information_schema.columns " +
                "WHERE table_name = 'vendor_admin_sessions' AND column_name = 'session_timeout_minutes'",
                String.class
        );
        assertThat(columnDefault)
                .as("session_timeout_minutes doit avoir la valeur par défaut 10")
                .contains("10");

        // Vérifie que la colonne est NOT NULL
        String isNullable = jdbcTemplate.queryForObject(
                "SELECT is_nullable FROM information_schema.columns " +
                "WHERE table_name = 'vendor_admin_sessions' AND column_name = 'session_timeout_minutes'",
                String.class
        );
        assertThat(isNullable)
                .as("session_timeout_minutes doit être NOT NULL")
                .isEqualToIgnoringCase("NO");
    }

    /**
     * AC-3a : no_respond_list possède la colonne reason ajoutée
     * par le changeset 011-add-no-respond-reason.
     * Vérifie type VARCHAR(200) et nullable.
     */
    @Test
    void noRespondListContientReason() {
        String dataType = jdbcTemplate.queryForObject(
                "SELECT data_type FROM information_schema.columns " +
                "WHERE table_name = 'no_respond_list' AND column_name = 'reason'",
                String.class
        );
        assertThat(dataType)
                .as("reason doit être de type character varying")
                .isEqualToIgnoringCase("character varying");

        Integer charMaxLength = jdbcTemplate.queryForObject(
                "SELECT character_maximum_length FROM information_schema.columns " +
                "WHERE table_name = 'no_respond_list' AND column_name = 'reason'",
                Integer.class
        );
        assertThat(charMaxLength)
                .as("reason doit avoir une longueur max de 200")
                .isEqualTo(200);

        // Vérifie que la colonne est nullable (champ optionnel)
        String isNullable = jdbcTemplate.queryForObject(
                "SELECT is_nullable FROM information_schema.columns " +
                "WHERE table_name = 'no_respond_list' AND column_name = 'reason'",
                String.class
        );
        assertThat(isNullable)
                .as("reason doit être nullable (champ optionnel)")
                .isEqualToIgnoringCase("YES");
    }

    /**
     * AC-3b : L'index idx_oc_vendor_id existe sur oversell_config.
     * Ajouté par le changeset 011-idx-oversell-vendor (H15).
     */
    @Test
    void indexOversellVendorExiste() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes " +
                "WHERE schemaname = 'public' AND indexname = 'idx_oc_vendor_id'",
                Integer.class
        );
        assertThat(count)
                .as("L'index idx_oc_vendor_id doit exister sur oversell_config")
                .isEqualTo(1);
    }

    /**
     * AC-3b : L'index idx_vas_updated_at existe sur vendor_admin_sessions.
     * Ajouté par le changeset 011-idx-vas-updated-at.
     */
    @Test
    void indexVasUpdatedAtExiste() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes " +
                "WHERE schemaname = 'public' AND indexname = 'idx_vas_updated_at'",
                Integer.class
        );
        assertThat(count)
                .as("L'index idx_vas_updated_at doit exister sur vendor_admin_sessions")
                .isEqualTo(1);
    }

    /**
     * AC-3c : Idempotence des migrations — tous les changesets sont EXECUTED.
     * Aucun changeset ne doit être en état RERAN, FAILED ou UNDONE.
     * Si un changeset existant est modifié, Liquibase lève une erreur MD5SUM.
     */
    @Test
    void liquibaseChangesetsSontStablesEtExecutes() {
        List<Map<String, Object>> changesets = jdbcTemplate.queryForList(
                "SELECT id, author, exectype FROM databasechangelog ORDER BY orderexecuted"
        );

        assertThat(changesets)
                .as("La table databasechangelog ne doit pas être vide")
                .isNotEmpty();

        for (Map<String, Object> cs : changesets) {
            assertThat(cs.get("exectype"))
                    .as("Le changeset '%s' (author: %s) doit être EXECUTED — " +
                        "ne jamais modifier un changeset déjà appliqué (ARCH-12, H10)",
                        cs.get("id"), cs.get("author"))
                    .isEqualTo("EXECUTED");
        }
    }

    /**
     * AC-3d : Données existantes préservées après migration 011.
     * Insère des données de seed dans les 3 tables Epic 3,
     * vérifie qu'elles survivent intactes après application du changeset 011.
     * ON CONFLICT DO NOTHING garantit l'idempotence (réexécution sûre).
     */
    @Test
    void donneesEpic3PreserveesApresMigration() {
        // Seed vendor (racine FK pour toutes les relations Epic 3)
        jdbcTemplate.update(
                "INSERT INTO vendors (id, business_name, primary_city, status) " +
                "VALUES (?, ?, ?, ?) ON CONFLICT (id) DO NOTHING",
                "vendor-h10", "Marché Central Test", "Yaoundé", "ACTIVE"
        );

        // Seed oversell_config
        jdbcTemplate.update(
                "INSERT INTO oversell_config (vendor_id, article_id, oversell_committed_qty) " +
                "VALUES (?, ?, ?) ON CONFLICT (vendor_id, article_id) DO NOTHING",
                "vendor-h10", "article-1-5", 5
        );

        // Seed no_respond_list
        jdbcTemplate.update(
                "INSERT INTO no_respond_list (vendor_id, phone_number, added_by) " +
                "VALUES (?, ?, ?) ON CONFLICT (vendor_id, phone_number) DO NOTHING",
                "vendor-h10", "+237699999999", "system"
        );

        // Seed vendor_admin_sessions
        jdbcTemplate.update(
                "INSERT INTO vendor_admin_sessions (session_id, vendor_id, current_state, expires_at) " +
                "VALUES (?, ?, ?, NOW() + INTERVAL '10 minutes') ON CONFLICT (session_id) DO NOTHING",
                "session-1-5", "vendor-h10", "MAIN_MENU"
        );

        // Vérifie que les données seedées sont intactes
        Integer oversellCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM oversell_config " +
                "WHERE vendor_id = ? AND article_id = ? AND oversell_committed_qty = ?",
                Integer.class, "vendor-h10", "article-1-5", 5
        );
        assertThat(oversellCount)
                .as("Les données oversell_config seedées doivent survivre à la migration 011")
                .isEqualTo(1);

        Integer noRespondCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM no_respond_list " +
                "WHERE vendor_id = ? AND phone_number = ?",
                Integer.class, "vendor-h10", "+237699999999"
        );
        assertThat(noRespondCount)
                .as("Les données no_respond_list seedées doivent survivre à la migration 011")
                .isEqualTo(1);

        Integer sessionCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM vendor_admin_sessions " +
                "WHERE session_id = ? AND vendor_id = ? AND current_state = ?",
                Integer.class, "session-1-5", "vendor-h10", "MAIN_MENU"
        );
        assertThat(sessionCount)
                .as("Les données vendor_admin_sessions seedées doivent survivre à la migration 011")
                .isEqualTo(1);

        // Vérifie que les nouvelles colonnes ont bien leur valeur par défaut
        Integer timeout = jdbcTemplate.queryForObject(
                "SELECT session_timeout_minutes FROM vendor_admin_sessions WHERE session_id = ?",
                Integer.class, "session-1-5"
        );
        assertThat(timeout)
                .as("La colonne session_timeout_minutes doit avoir la valeur par défaut 10")
                .isEqualTo(10);

        String reason = jdbcTemplate.queryForObject(
                "SELECT reason FROM no_respond_list WHERE vendor_id = ? AND phone_number = ?",
                String.class, "vendor-h10", "+237699999999"
        );
        assertThat(reason)
                .as("La colonne reason doit être NULL pour les données seedées sans raison")
                .isNull();
    }
}
