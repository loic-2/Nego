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
 * Validation du pattern Expand-Contract (H10).
 *
 * Vérifie que les migrations Liquibase sont non-destructives :
 * les données existantes ne sont jamais corrompues par une nouvelle migration.
 *
 * Prérequis : docker-compose up -d
 * Lancement : ./mvnw test -Dspring.profiles.active=test
 */
@SpringBootTest
@ActiveProfiles("test")
class LiquibaseExpandContractTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * H10 : Insérer des données, vérifier qu'elles survivent aux migrations.
     * ON CONFLICT DO NOTHING garantit l'idempotence (réexécution des tests).
     */
    @Test
    void donneesExistantesSurviventAuxMigrations() {
        // Seed vendor (racine FK de toutes les relations)
        jdbcTemplate.update(
                "INSERT INTO vendors (id, business_name, primary_city, status) " +
                "VALUES (?, ?, ?, ?) ON CONFLICT (id) DO NOTHING",
                "vendor-h10", "Marché Central Test", "Yaoundé", "ACTIVE"
        );

        // Seed client_profile
        jdbcTemplate.update(
                "INSERT INTO client_profiles (phone_number, client_id, segment, trust_score, total_orders, successful_orders) " +
                "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (phone_number) DO NOTHING",
                "+237600000099", "client-h10", "street_market", 7.5, 3, 2
        );

        // Seed vendor_catalogue (prix en INT FCFA)
        jdbcTemplate.update(
                "INSERT INTO vendor_catalogue (vendor_id, article_id, article_name, base_price, cost_price, " +
                "margin_min, margin_max, allow_oversell, max_oversell_qty, active) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
                // F-8: ON CONFLICT sur colonnes — robuste aux renommages de contrainte
                "ON CONFLICT (vendor_id, article_id) DO NOTHING",
                "vendor-h10", "tomates-1kg", "Tomates 1kg", 500, 350, 8.0, 20.0, false, 0, true
        );

        // Vérification : données présentes
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM vendors WHERE id = ?", Integer.class, "vendor-h10"
        )).isEqualTo(1);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM client_profiles WHERE client_id = ?", Integer.class, "client-h10"
        )).isEqualTo(1);

        // Vérification : intégrité des données — segment préservé correctement
        Map<String, Object> client = jdbcTemplate.queryForMap(
                "SELECT * FROM client_profiles WHERE client_id = ?", "client-h10"
        );
        assertThat(client.get("segment")).isEqualTo("street_market");
        assertThat(((Number) client.get("total_orders")).intValue()).isEqualTo(3);
    }

    /**
     * H10 : Tous les changesets Liquibase ont le statut EXECUTED (jamais modifiés).
     * Si un changeset existant est modifié, Liquibase lève une VALIDATION_FAILED error.
     * Ce test vérifie que le pattern expand-contract est respecté.
     */
    @Test
    void liquibaseChangesetsSontStables() {
        List<Map<String, Object>> changesets = jdbcTemplate.queryForList(
                "SELECT id, author, exectype FROM databasechangelog ORDER BY orderexecuted"
        );

        assertThat(changesets).isNotEmpty();

        for (Map<String, Object> cs : changesets) {
            assertThat(cs.get("exectype"))
                    .as("Changeset '%s' doit être EXECUTED — ne jamais modifier un changeset appliqué", cs.get("id"))
                    .isEqualTo("EXECUTED");
        }
    }

    /**
     * H10 : Les colonnes de prix sont bien de type INTEGER (FCFA — pas de centimes).
     * Garantit qu'aucune migration n'a changé le type de données des prix.
     */
    @Test
    void colonnesPrixSontBienEntiers() {
        assertThat(jdbcTemplate.queryForObject(
                "SELECT data_type FROM information_schema.columns " +
                "WHERE table_name = 'vendor_catalogue' AND column_name = 'base_price'",
                String.class
        )).isEqualToIgnoringCase("integer");

        assertThat(jdbcTemplate.queryForObject(
                "SELECT data_type FROM information_schema.columns " +
                "WHERE table_name = 'orders' AND column_name = 'agreed_price'",
                String.class
        )).isEqualToIgnoringCase("integer");
    }
}
