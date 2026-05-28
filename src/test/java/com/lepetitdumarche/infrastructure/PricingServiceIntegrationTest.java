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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Story 1.3 — AC-2 : Tests d'intégration Testcontainers Redis + PostgreSQL complets (T2).
 *
 * Démarre ses propres containers (indépendant de docker-compose).
 * Valide le cycle complet : DB → cache Redis → cache hit au second appel.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
@DisplayName("PricingService - Intégration Testcontainers Redis + PostgreSQL (Story 1.3 AC-2)")
class PricingServiceIntegrationTest {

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
        // Redis — surcharge le profil test (cache.type: none) pour activer Redis réel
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

    private static final String VENDOR_ID = "vendor-integ-test-001";
    private static final String ARTICLE_ID = "riz-001";

    @BeforeEach
    void seedData() {
        // Nettoyer
        vendorCatalogueRepository.deleteAll();
        vendorRepository.deleteAll();

        // Créer le vendor (FK obligatoire)
        Vendor vendor = new Vendor();
        vendor.setId(VENDOR_ID);
        vendor.setBusinessName("Chez Mami Ngoh Test");
        vendor.setPrimaryCity("Yaoundé");
        vendor.setStatus("ACTIVE");
        vendor.setCreatedAt(LocalDateTime.now());
        vendorRepository.save(vendor);

        // Créer l'article dans le catalogue
        VendorCatalogue catalogue = new VendorCatalogue();
        catalogue.setVendor(vendor);
        catalogue.setArticleId(ARTICLE_ID);
        catalogue.setArticleName("Riz de Qualité");
        catalogue.setBasePrice(4000);        // 4000 FCFA
        catalogue.setCostPrice(3000);        // 3000 FCFA
        catalogue.setMarginMin(new BigDecimal("8.0"));   // 8% minimum
        catalogue.setMarginMax(new BigDecimal("20.0"));
        catalogue.setVolumeBreakpoints("[{\"qty\":10,\"discount\":2},{\"qty\":25,\"discount\":5}]");
        catalogue.setAllowOversell(false);
        catalogue.setMaxOversellQty(0);
        catalogue.setActive(true);
        catalogue.setUpdatedAt(LocalDateTime.now());
        vendorCatalogueRepository.save(catalogue);
    }

    @Test
    @DisplayName("Premier appel → charge depuis PostgreSQL, met en cache Redis")
    void firstCall_loadsFromPostgresAndCachesInRedis() {
        // Capture les logs pour vérifier "Cache miss"
        Logger pricingLogger = (Logger) LoggerFactory.getLogger(PricingService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        pricingLogger.addAppender(appender);

        try {
            // WHEN : premier appel (cache vide)
            PricingResult result = pricingService.calculatePrice(
                    VENDOR_ID, ARTICLE_ID, 1, "session-integ-001");

            // THEN : résultat correct
            assertThat(result).isNotNull();
            assertThat(result.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);
            assertThat(result.basePrice()).isEqualTo(4000);
            assertThat(result.suggestedPrice()).isEqualTo(4000); // qty=1, pas de discount
            assertThat(result.minAllowedPrice()).isEqualTo((int) Math.ceil(4000 * (1 - 8.0 / 100)));

            // LOG : "Cache miss" doit apparaître (chargé depuis DB)
            List<ILoggingEvent> cacheMissLogs = appender.list.stream()
                    .filter(e -> e.getFormattedMessage().contains("Cache miss"))
                    .toList();
            assertThat(cacheMissLogs)
                    .as("Premier appel doit logger 'Cache miss' (chargé depuis PostgreSQL)")
                    .isNotEmpty();

        } finally {
            pricingLogger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("Second appel même session → hit depuis Redis (cache hit)")
    void secondCall_sameSession_hitFromRedisCache() {
        // Premier appel pour peupler le cache
        pricingService.calculatePrice(VENDOR_ID, ARTICLE_ID, 1, "session-integ-002");

        // Capture logs pour le second appel
        Logger pricingLogger = (Logger) LoggerFactory.getLogger(PricingService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        pricingLogger.addAppender(appender);

        try {
            // WHEN : second appel avec la même session (doit venir du snapshot Redis)
            PricingResult result = pricingService.calculatePrice(
                    VENDOR_ID, ARTICLE_ID, 1, "session-integ-002");

            // THEN : résultat identique
            assertThat(result).isNotNull();
            assertThat(result.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);

            // LOG : "Cache hit" doit apparaître (session snapshot Redis)
            List<ILoggingEvent> cacheHitLogs = appender.list.stream()
                    .filter(e -> e.getFormattedMessage().contains("Cache hit"))
                    .toList();
            assertThat(cacheHitLogs)
                    .as("Second appel même session doit logger 'Cache hit' (depuis Redis)")
                    .isNotEmpty();

            // NFR-14 : aucune valeur numérique de prix dans les logs
            appender.list.forEach(log -> {
                String msg = log.getFormattedMessage();
                // Vérifie qu'il n'y a pas de valeurs de prix (4 chiffres consécutifs = prix FCFA)
                assertThat(msg)
                        .as("NFR-14 : pas de valeur de prix dans le log: " + msg)
                        .doesNotMatch(Pattern.compile(".*\\bsuggestedPrice=\\d+\\b.*"))
                        .doesNotMatch(Pattern.compile(".*\\bbasePrice=\\d+\\b.*"))
                        .doesNotMatch(Pattern.compile(".*\\bminAllowedPrice=\\d+\\b.*"));
            });

        } finally {
            pricingLogger.detachAppender(appender);
        }
    }

    @Test
    @DisplayName("Calcul avec volume discount — 25 unités → 5% discount")
    void calculatePrice_withVolumeDiscount_appliesCorrectDiscount() {
        // WHEN : 25 unités → breakpoint 5% s'applique
        PricingResult result = pricingService.calculatePrice(
                VENDOR_ID, ARTICLE_ID, 25, "session-integ-003");

        // THEN : discount 5% sur basePrice 4000 → suggestedPrice = 3800
        assertThat(result.suggestedPrice()).isEqualTo(3800);
        assertThat(result.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);
        // minAllowedPrice = ceil(4000 * 0.92) = 3680
        assertThat(result.minAllowedPrice()).isEqualTo((int) Math.ceil(4000 * 0.92));
        assertThat(result.maxDiscount()).isEqualTo(result.suggestedPrice() - result.minAllowedPrice());
    }
}
