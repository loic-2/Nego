package com.lepetitdumarche.infrastructure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests d'intégration Liquibase.
 *
 * Prérequis : docker-compose up -d (PostgreSQL doit être démarré)
 * Lancement : ./mvnw test -Dspring.profiles.active=test
 *
 * Aucune dépendance Docker dans le code — Docker est géré hors du projet.
 */
@SpringBootTest
@ActiveProfiles("test")
class LiquibaseMigrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * AC-3 : La connexion à PostgreSQL via HikariCP fonctionne.
     */
    @Test
    void connexionPostgresEstOperationnelle() {
        Integer result = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
        assertThat(result).isEqualTo(1);
    }

    /**
     * AC-5 : Les 12 tables requises existent après les migrations Liquibase.
     */
    @Test
    void toutesLesTablesRequisesSontCreees() {
        List<String> tablesAttendues = List.of(
                // Epic 1 — tables métier
                "vendors",
                "vendor_phone_numbers",
                "client_profiles",
                "vendor_catalogue",
                "vendor_personas",
                "conversations",
                "negotiations",
                "orders",
                "audit_log",
                // Epic 3 — fondations créées dans Epic 1 (ARCH-14)
                "oversell_config",
                "no_respond_list",
                "vendor_admin_sessions"
        );

        for (String table : tablesAttendues) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables " +
                    "WHERE table_schema = 'public' AND table_name = ?",
                    Integer.class, table
            );
            assertThat(count)
                    .as("La table '%s' doit exister après les migrations Liquibase", table)
                    .isEqualTo(1);
        }
    }

    /**
     * AC-6 : Les index de performance critiques existent.
     */
    @Test
    void indexDePerformanceExistent() {
        List<String> indexAttendus = List.of(
                "idx_client_vendor",
                "idx_vendor_created",
                "idx_client_status",
                "idx_vendor_status",
                "idx_vpn_phone_number",
                "idx_vendor_audit",
                "idx_no_respond",
                // Story 1.5 — Epic 3 schema evolution (011)
                "idx_oc_vendor_id",
                "idx_vas_updated_at"
        );

        for (String index : indexAttendus) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = 'public' AND indexname = ?",
                    Integer.class, index
            );
            assertThat(count)
                    .as("L'index '%s' doit exister", index)
                    .isEqualTo(1);
        }
    }

    /**
     * AC-5 : vendor_catalogue possède les colonnes oversell (FR-19).
     */
    @Test
    void vendorCatalogueContientColonnesOversell() {
        for (String col : List.of("allow_oversell", "max_oversell_qty", "base_price", "cost_price")) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns " +
                    "WHERE table_name = 'vendor_catalogue' AND column_name = ?",
                    Integer.class, col
            );
            assertThat(count).as("Colonne vendor_catalogue.%s manquante", col).isEqualTo(1);
        }
    }

    /**
     * AC-5 : vendor_admin_sessions.context_data est de type JSONB (ARCH-14).
     */
    @Test
    void vendorAdminSessionsContextDataEstJsonb() {
        String type = jdbcTemplate.queryForObject(
                "SELECT data_type FROM information_schema.columns " +
                "WHERE table_name = 'vendor_admin_sessions' AND column_name = 'context_data'",
                String.class
        );
        assertThat(type).isEqualToIgnoringCase("jsonb");
    }

    /**
     * AC-4 : Le changelog Liquibase contient tous les changesets attendus.
     */
    @Test
    void liquibaseAAppliqueTousLesChangesets() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM databasechangelog", Integer.class
        );
        assertThat(count)
                .as("Au moins 13 changesets doivent être appliqués (incluant les 4 nouveaux de Story 1.5)")
                .isGreaterThanOrEqualTo(13);
    }

    /**
     * Story 1.5 (AC-4) : vendor_admin_sessions contient la colonne session_timeout_minutes
     * ajoutée par le changeset 011-add-session-timeout.
     */
    @Test
    void vendorAdminSessionsContientNouvellesColonnes() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns " +
                "WHERE table_name = 'vendor_admin_sessions' AND column_name = 'session_timeout_minutes'",
                Integer.class
        );
        assertThat(count)
                .as("vendor_admin_sessions doit contenir la colonne session_timeout_minutes (Story 1.5)")
                .isEqualTo(1);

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
     * Story 1.5 (AC-4) : no_respond_list contient la colonne reason
     * ajoutée par le changeset 011-add-no-respond-reason.
     */
    @Test
    void noRespondListContientColonnes() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns " +
                "WHERE table_name = 'no_respond_list' AND column_name = 'reason'",
                Integer.class
        );
        assertThat(count)
                .as("no_respond_list doit contenir la colonne reason (Story 1.5)")
                .isEqualTo(1);

        Integer charMaxLength = jdbcTemplate.queryForObject(
                "SELECT character_maximum_length FROM information_schema.columns " +
                "WHERE table_name = 'no_respond_list' AND column_name = 'reason'",
                Integer.class
        );
        assertThat(charMaxLength)
                .as("reason doit avoir une longueur max de 200")
                .isEqualTo(200);
    }
}
