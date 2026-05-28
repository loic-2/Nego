package com.lepetitdumarche.infrastructure;

import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import com.lepetitdumarche.repository.VendorRepository;
import com.lepetitdumarche.service.PricingResult;
import com.lepetitdumarche.service.PricingService;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Story 1.3 — AC-3, AC-5 : Test de fallback Redis → PostgreSQL avec arrêt brutal
 * du container Redis. Valide que le système reste opérationnel sans cache.
 *
 * AC-3 : Redis KO → retourne même résultat depuis PostgreSQL
 * AC-5 : Gate DoD Epic 1 — fallback DB < 500ms
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
@TestMethodOrder(MethodOrderer.MethodName.class)
@DisplayName("PricingService - Fallback Redis KO → PostgreSQL (Story 1.3 AC-3, AC-5)")
class PricingFallbackTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("lepetit_test")
            .withUsername("lepetit")
            .withPassword("lepetit");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        // PostgreSQL
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        // Redis
        registry.add("spring.cache.type", () -> "redis");
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
    }

    @Autowired
    private PricingService pricingService;

    @Autowired
    private VendorRepository vendorRepository;

    @Autowired
    private VendorCatalogueRepository vendorCatalogueRepository;

    private static final String VENDOR_ID = "vendor-fallback-001";
    private static final String ARTICLE_ID = "huile-001";

    private ListAppender<ILoggingEvent> listAppender;
    private Logger pricingServiceLogger;

    @BeforeAll
    static void verifyContainersRunning() {
        assertThat(postgres.isRunning()).as("PostgreSQL doit être démarré").isTrue();
        assertThat(redis.isRunning()).as("Redis doit être démarré").isTrue();
    }

    @BeforeEach
    void seedDataAndSetupLogCapture() {
        // Nettoyer
        vendorCatalogueRepository.deleteAll();
        vendorRepository.deleteAll();

        // Créer le vendor
        Vendor vendor = new Vendor();
        vendor.setId(VENDOR_ID);
        vendor.setBusinessName("Fallback Test Vendor");
        vendor.setPrimaryCity("Douala");
        vendor.setStatus("ACTIVE");
        vendor.setCreatedAt(LocalDateTime.now());
        vendorRepository.save(vendor);

        // Créer l'article
        VendorCatalogue catalogue = new VendorCatalogue();
        catalogue.setVendor(vendor);
        catalogue.setArticleId(ARTICLE_ID);
        catalogue.setArticleName("Huile de Palme Premium");
        catalogue.setBasePrice(5000);
        catalogue.setCostPrice(3500);
        catalogue.setMarginMin(new BigDecimal("10.0"));
        catalogue.setMarginMax(new BigDecimal("25.0"));
        catalogue.setVolumeBreakpoints("[{\"qty\":10,\"discount\":2},{\"qty\":25,\"discount\":5}]");
        catalogue.setAllowOversell(false);
        catalogue.setMaxOversellQty(0);
        catalogue.setActive(true);
        catalogue.setUpdatedAt(LocalDateTime.now());
        vendorCatalogueRepository.save(catalogue);

        // Setup capture de logs
        pricingServiceLogger = (Logger) LoggerFactory.getLogger(PricingService.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        pricingServiceLogger.addAppender(listAppender);
    }

    @Test
    @DisplayName("AC-3 : Redis KO → fallback PostgreSQL, même résultat, log WARN capturé, pas d'exception")
    void givenRedisStopped_whenCalculatePrice_thenReturnsSameResultFromPostgres() {
        // ── Phase 1 : Population du cache Redis ──
        PricingResult resultBefore = pricingService.calculatePrice(
                VENDOR_ID, ARTICLE_ID, 5, "session-fallback-001");

        assertThat(resultBefore).isNotNull();
        assertThat(resultBefore.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);
        int expectedPrice = resultBefore.suggestedPrice();

        // ── Phase 2 : Arrêt brutal de Redis ──
        redis.stop();
        assertThat(redis.isRunning())
                .as("Redis doit être arrêté pour simuler la panne")
                .isFalse();

        // Réinitialiser le logger pour ne capturer que les logs post-panne
        pricingServiceLogger.detachAppender(listAppender);
        listAppender = new ListAppender<>();
        listAppender.start();
        pricingServiceLogger.addAppender(listAppender);

        // ── Phase 3 : Recalcul après panne Redis ──
        PricingResult resultAfter;
        try {
            resultAfter = pricingService.calculatePrice(
                    VENDOR_ID, ARTICLE_ID, 5, "session-fallback-002");
        } finally {
            // Nettoyer le logger
            pricingServiceLogger.detachAppender(listAppender);
        }

        // THEN : résultat identique (fallback PostgreSQL)
        assertThat(resultAfter).isNotNull();
        assertThat(resultAfter.suggestedPrice())
                .as("Le prix doit être identique après fallback PostgreSQL")
                .isEqualTo(expectedPrice);
        assertThat(resultAfter.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);

        // THEN : log WARN "Redis unavailable" capturé
        List<ILoggingEvent> warnLogs = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .filter(e -> e.getFormattedMessage().contains("Redis unavailable"))
                .toList();
        assertThat(warnLogs)
                .as("Doit émettre WARN 'Redis unavailable' après arrêt Redis")
                .isNotEmpty();

        // THEN : aucune exception propagée
        assertDoesNotThrow(() -> pricingService.calculatePrice(
                VENDOR_ID, ARTICLE_ID, 1, "session-fallback-003"),
                "Le service doit rester opérationnel malgré Redis KO");
    }

    @Test
    @DisplayName("AC-5 : Gate DoD Epic 1 — fallback DB < 500ms avec Redis KO")
    void givenRedisStopped_whenCalculatePrice_thenFallbackUnder500ms() {
        // Phase 1 : Population du cache
        pricingService.calculatePrice(VENDOR_ID, ARTICLE_ID, 1, "session-perf-001");

        // Phase 2 : Arrêt Redis
        redis.stop();

        // Phase 3 : Mesure de performance fallback
        long start = System.nanoTime();
        PricingResult result = pricingService.calculatePrice(
                VENDOR_ID, ARTICLE_ID, 1, "session-perf-002");
        long durationNs = System.nanoTime() - start;
        long durationMs = durationNs / 1_000_000;

        // THEN : résultat correct
        assertThat(result).isNotNull();
        assertThat(result.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);

        // THEN : latence < 500ms (NFR DoD Epic 1)
        assertThat(durationMs)
                .as("Fallback PostgreSQL doit prendre moins de 500ms (gate DoD Epic 1). " +
                    "Durée mesurée: %d ms", durationMs)
                .isLessThan(500);
    }
}
