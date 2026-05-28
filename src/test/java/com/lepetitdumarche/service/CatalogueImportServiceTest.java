package com.lepetitdumarche.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.api.dto.CatalogueImportRequest;
import com.lepetitdumarche.api.dto.CatalogueImportResponse;
import com.lepetitdumarche.api.dto.CatalogueItemImportRequest;
import com.lepetitdumarche.api.dto.PersonaConfigRequest;
import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.domain.VendorPersona;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import com.lepetitdumarche.repository.VendorPersonaRepository;
import com.lepetitdumarche.repository.VendorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * CatalogueImportServiceTest — Tests unitaires Story 3.1 (AC-2, AC-3).
 *
 * Tests sans infrastructure (mockés) — rapides, exécutables sans Docker.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("CatalogueImportService - Tests unitaires (Story 3.1)")
class CatalogueImportServiceTest {

    @Mock
    private VendorRepository vendorRepository;

    @Mock
    private VendorCatalogueRepository vendorCatalogueRepository;

    @Mock
    private VendorPersonaRepository vendorPersonaRepository;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private CatalogueImportService catalogueImportService;

    private static final String VENDOR_ID = "vendor_test_001";
    private Vendor testVendor;

    @BeforeEach
    void setUp() {
        testVendor = new Vendor();
        testVendor.setId(VENDOR_ID);
        testVendor.setBusinessName("Test Vendor");
        testVendor.setPrimaryCity("Yaoundé");
        testVendor.setStatus("ACTIVE");

        when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(testVendor));
        when(redisTemplate.keys(anyString())).thenReturn(Set.of());
    }

    // ──────────────────────── Import Catalogue ────────────────────────

    @Nested
    @DisplayName("Import catalogue")
    class ImportCatalogue {

        @Test
        @DisplayName("Import 3 nouveaux articles — tous importés")
        void importNewArticles() {
            // Given — native upsert doesn't need a find stub (single atomic operation)
            CatalogueImportRequest request = new CatalogueImportRequest(List.of(
                    item("riz_25kg", "Riz 25kg", 12500, 11000, 8, 15, false, 0),
                    item("tomate_caisse", "Tomate (caisse)", 3500, 2800, 10, 20, false, 0),
                    item("sucre_1kg", "Sucre 1kg", 900, 750, 3, 8, false, 0)
            ));

            // When
            CatalogueImportResponse result = catalogueImportService.importCatalogue(VENDOR_ID, request);

            // Then
            assertThat(result.itemsImported()).isEqualTo(3);
            assertThat(result.itemsSkipped()).isEqualTo(0);
            assertThat(result.errors()).isEmpty();
            verify(vendorCatalogueRepository, times(3)).upsertNative(any(VendorCatalogue.class));
        }

        @Test
        @DisplayName("Import avec upsert — article existant mis à jour (native upsert)")
        void upsertExistingArticle() {
            // Native upsert est atomique — pas besoin de mock find/save
            // upsertNative fait INSERT ... ON CONFLICT DO UPDATE directement en DB
            CatalogueImportRequest request = new CatalogueImportRequest(List.of(
                    item("riz_25kg", "Riz 25kg", 13000, 11200, 8, 15, false, 0)
            ));

            CatalogueImportResponse result = catalogueImportService.importCatalogue(VENDOR_ID, request);

            // Native upsert = toujours "imported" (l'opération réussit qu'il y ait INSERT ou UPDATE)
            assertThat(result.itemsImported()).isEqualTo(1);
            assertThat(result.itemsSkipped()).isEqualTo(0);
            verify(vendorCatalogueRepository).upsertNative(any(VendorCatalogue.class));
        }

        @Test
        @DisplayName("Article avec basePrice <= 0 — rejeté, les autres importés")
        void rejectInvalidPrice() {
            // Native upsert — pas besoin de stub find

            CatalogueImportRequest request = new CatalogueImportRequest(List.of(
                    item("riz_25kg", "Riz 25kg", 12500, 11000, 8, 15, false, 0),
                    item("invalide", "Article Invalide", 0, 750, 3, 8, false, 0), // invalide
                    item("sucre_1kg", "Sucre 1kg", 900, 750, 3, 8, false, 0)
            ));

            CatalogueImportResponse result = catalogueImportService.importCatalogue(VENDOR_ID, request);

            assertThat(result.itemsImported()).isEqualTo(2);
            assertThat(result.errors()).isNotEmpty();
            assertThat(result.errors().get(0).articleId()).isEqualTo("invalide");
        }

        @Test
        @DisplayName("Oversell incohérent — allowOversell=true, maxOversellQty=0")
        void rejectInconsistentOversell() {
            CatalogueImportRequest request = new CatalogueImportRequest(List.of(
                    item("riz_25kg", "Riz 25kg", 12500, 11000, 8, 15, true, 0) // incohérent
            ));

            CatalogueImportResponse result = catalogueImportService.importCatalogue(VENDOR_ID, request);

            assertThat(result.itemsImported()).isEqualTo(0);
            assertThat(result.errors()).hasSize(1);
            assertThat(result.errors().get(0).message()).contains("maxOversellQty > 0");
        }

        @Test
        @DisplayName("Volume breakpoints JSON invalide — rejeté avec message clair")
        void rejectInvalidJsonBreakpoints() {
            CatalogueImportRequest request = new CatalogueImportRequest(List.of(
                    new CatalogueItemImportRequest("riz_25kg", "Riz 25kg", 12500, 11000,
                            BigDecimal.valueOf(8), BigDecimal.valueOf(15), 200,
                            "not-valid-json", false, 0)
            ));

            CatalogueImportResponse result = catalogueImportService.importCatalogue(VENDOR_ID, request);

            assertThat(result.itemsImported()).isEqualTo(0);
            assertThat(result.errors()).hasSize(1);
            assertThat(result.errors().get(0).message()).contains("JSON invalide");
        }

        @Test
        @DisplayName("Batch processing — items valides importés même si d'autres échouent")
        void batchPartialSuccess() {
            CatalogueImportRequest request = new CatalogueImportRequest(List.of(
                    item("riz_25kg", "Riz 25kg", 12500, 11000, 8, 15, false, 0),
                    item("bad1", "Bad Article", 0, 750, 3, 8, false, 0), // invalide
                    item("sucre_1kg", "Sucre 1kg", 900, 750, 3, 8, false, 0),
                    item("bad2", "Bad Oversell", 3000, 2000, 5, 10, true, 0) // invalide
            ));

            CatalogueImportResponse result = catalogueImportService.importCatalogue(VENDOR_ID, request);

            assertThat(result.itemsImported()).isEqualTo(2);
            assertThat(result.errors()).isNotEmpty();
        }
    }

    // ──────────────────────── Persona ────────────────────────

    @Nested
    @DisplayName("Configuration persona")
    class PersonaConfig {

        @Test
        @DisplayName("Création initiale du persona")
        void createPersona() {
            when(vendorPersonaRepository.findByVendorId(VENDOR_ID)).thenReturn(Optional.empty());

            PersonaConfigRequest request = new PersonaConfigRequest(
                    VENDOR_ID, "professional", 4, 3, 4, List.of("scarcity", "loyalty"));

            VendorPersona result = catalogueImportService.configurePersona(request);

            assertThat(result.getToneBaseline()).isEqualTo("professional");
            assertThat(result.getWarmthLevelStreetMarket()).isEqualTo(4);
            verify(vendorPersonaRepository).save(any(VendorPersona.class));
        }

        @Test
        @DisplayName("Modification des warmth levels (toneBaseline inchangé) — OK")
        void updateWarmthLevels() {
            VendorPersona existing = new VendorPersona();
            existing.setVendor(testVendor);
            existing.setToneBaseline("professional");
            existing.setWarmthLevelStreetMarket(4);
            existing.setWarmthLevelB2b(3);
            existing.setWarmthLevelYouth(4);
            when(vendorPersonaRepository.findByVendorId(VENDOR_ID)).thenReturn(Optional.of(existing));

            PersonaConfigRequest request = new PersonaConfigRequest(
                    VENDOR_ID, "professional", 5, 4, 5, List.of("scarcity"));

            VendorPersona result = catalogueImportService.configurePersona(request);

            assertThat(result.getWarmthLevelStreetMarket()).isEqualTo(5);
            assertThat(result.getWarmthLevelB2b()).isEqualTo(4);
            assertThat(result.getToneBaseline()).isEqualTo("professional"); // inchangé
        }

        @Test
        @DisplayName("Tentative de modification du toneBaseline — ToneBaselineLockedException")
        void toneBaselineLocked() {
            VendorPersona existing = new VendorPersona();
            existing.setVendor(testVendor);
            existing.setToneBaseline("professional");
            existing.setWarmthLevelStreetMarket(4);
            existing.setWarmthLevelB2b(3);
            existing.setWarmthLevelYouth(4);
            when(vendorPersonaRepository.findByVendorId(VENDOR_ID)).thenReturn(Optional.of(existing));

            PersonaConfigRequest request = new PersonaConfigRequest(
                    VENDOR_ID, "friendly", 4, 3, 4, List.of("scarcity"));

            assertThatThrownBy(() -> catalogueImportService.configurePersona(request))
                    .isInstanceOf(ToneBaselineLockedException.class)
                    .hasMessageContaining("locked");
        }

        @Test
        @DisplayName("toneBaseline invalide — IllegalArgumentException")
        void invalidToneBaseline() {
            when(vendorPersonaRepository.findByVendorId(VENDOR_ID)).thenReturn(Optional.empty());

            PersonaConfigRequest request = new PersonaConfigRequest(
                    VENDOR_ID, "angry_boss", 4, 3, 4, List.of());

            assertThatThrownBy(() -> catalogueImportService.configurePersona(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("toneBaseline invalide");
        }

        @Test
        @DisplayName("GET persona — retourne le persona configuré")
        void getPersona() {
            VendorPersona existing = new VendorPersona();
            existing.setVendor(testVendor);
            existing.setToneBaseline("professional");
            when(vendorPersonaRepository.findByVendorId(VENDOR_ID)).thenReturn(Optional.of(existing));

            Optional<VendorPersona> result = catalogueImportService.getPersona(VENDOR_ID);

            assertThat(result).isPresent();
            assertThat(result.get().getToneBaseline()).isEqualTo("professional");
        }

        @Test
        @DisplayName("GET persona — empty si non configuré")
        void getPersonaNotFound() {
            when(vendorPersonaRepository.findByVendorId(VENDOR_ID)).thenReturn(Optional.empty());

            Optional<VendorPersona> result = catalogueImportService.getPersona(VENDOR_ID);

            assertThat(result).isEmpty();
        }
    }

    // ──────────────────────── Helper ────────────────────────

    private CatalogueItemImportRequest item(String articleId, String articleName,
                                            int basePrice, int costPrice,
                                            int marginMin, int marginMax,
                                            boolean allowOversell, int maxOversellQty) {
        return new CatalogueItemImportRequest(
                articleId, articleName, basePrice, costPrice,
                BigDecimal.valueOf(marginMin), BigDecimal.valueOf(marginMax),
                100, null, allowOversell, maxOversellQty);
    }
}
