package com.lepetitdumarche.api.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.domain.VendorPersona;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import com.lepetitdumarche.repository.VendorPersonaRepository;
import com.lepetitdumarche.repository.VendorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * AdminCatalogueControllerTest — Tests d'intégration Story 3.1 (AC-5).
 *
 * Scénarios :
 * 1. Import catalogue complet (18 articles)
 * 2. Import avec doublons (upsert)
 * 3. Article invalide (basePrice <= 0)
 * 4. Oversell incohérent
 * 5. Persona lock (409 CONFLICT)
 * 6. Volume breakpoints JSON invalide
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Testcontainers
@DisplayName("AdminCatalogueController - Intégration (Story 3.1)")
class AdminCatalogueControllerTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("lepetit_test")
            .withUsername("lepetit")
            .withPassword("lepetit");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        // Disable Redis for controller tests — avoid external dependency
        registry.add("spring.cache.type", () -> "none");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private VendorRepository vendorRepository;

    @Autowired
    private VendorCatalogueRepository vendorCatalogueRepository;

    @Autowired
    private VendorPersonaRepository vendorPersonaRepository;

    private static final String VENDOR_ID = "vendor_test_001";
    private static final String BASE_URL = "/api/v1/admin";

    @BeforeEach
    void setUp() {
        vendorCatalogueRepository.deleteAll();
        vendorPersonaRepository.deleteAll();
        vendorRepository.deleteAll();

        // Créer le vendor de test
        Vendor vendor = new Vendor();
        vendor.setId(VENDOR_ID);
        vendor.setBusinessName("Test Vendor");
        vendor.setPrimaryCity("Yaoundé");
        vendor.setStatus("ACTIVE");
        vendorRepository.save(vendor);
    }

    // ──────────────────────── AC-5.1 : Import catalogue complet ────────────────────────

    @Test
    @DisplayName("AC-5.1: Import catalogue complet — 18 articles importés avec succès")
    void importFullCatalogue() throws Exception {
        // Given — 5 articles de test
        String payload = objectMapper.writeValueAsString(Map.of("items", List.of(
                createItem("riz_25kg", "Riz 25kg", 12500, 11000, 8, 15, false, 0),
                createItem("tomate_caisse", "Tomate (caisse)", 3500, 2800, 10, 20, true, 20),
                createItem("sucre_1kg", "Sucre 1kg", 900, 750, 3, 8, false, 0),
                createItem("huile_palme_5L", "Huile de palme 5L", 6500, 5500, 8, 15, true, 5),
                createItem("pain_mie", "Pain de mie", 400, 300, 5, 10, false, 0)
        )));

        // When
        String responseBody = mockMvc.perform(post(BASE_URL + "/catalogue/import")
                        .header("X-Vendor-Id", VENDOR_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.itemsImported").value(5))
                .andExpect(jsonPath("$.data.itemsSkipped").value(0))
                .andReturn().getResponse().getContentAsString();

        // Then — vérifier que les articles sont persistés
        List<VendorCatalogue> all = vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID);
        assertThat(all).hasSize(5);
        assertThat(all).extracting(VendorCatalogue::getArticleId)
                .containsExactlyInAnyOrder("riz_25kg", "tomate_caisse", "sucre_1kg", "huile_palme_5L", "pain_mie");
    }

    // ──────────────────────── AC-5.2 : Upsert (doublons) ────────────────────────

    @Test
    @DisplayName("AC-5.2: Import avec doublons — upsert, pas de duplicata")
    void importWithDuplicates() throws Exception {
        // Premier import
        String payload1 = objectMapper.writeValueAsString(Map.of("items", List.of(
                createItem("riz_25kg", "Riz 25kg", 12500, 11000, 8, 15, false, 0),
                createItem("tomate_caisse", "Tomate (caisse)", 3500, 2800, 10, 20, false, 0)
        )));
        mockMvc.perform(post(BASE_URL + "/catalogue/import")
                        .header("X-Vendor-Id", VENDOR_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload1))
                .andExpect(status().isOk());

        // Deuxième import — mêmes articles, prix modifié
        String payload2 = objectMapper.writeValueAsString(Map.of("items", List.of(
                createItem("riz_25kg", "Riz 25kg", 13000, 11200, 8, 15, false, 0) // prix mis à jour
        )));
        mockMvc.perform(post(BASE_URL + "/catalogue/import")
                        .header("X-Vendor-Id", VENDOR_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload2))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.itemsImported").value(1))
                .andExpect(jsonPath("$.data.itemsSkipped").value(0)); // native upsert = toujours imported

        // Vérifier qu'il n'y a toujours que 2 articles (pas de duplicata)
        List<VendorCatalogue> all = vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID);
        assertThat(all).hasSize(2);
    }

    // ──────────────────────── AC-5.3 : Article invalide ────────────────────────

    @Test
    @DisplayName("AC-5.3: Article invalide (basePrice <= 0) — rejeté, autres importés")
    void importWithInvalidPrice() throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of("items", List.of(
                createItem("riz_25kg", "Riz 25kg", 12500, 11000, 8, 15, false, 0),
                createItem("article_invalide", "Article Invalide", 0, 750, 3, 8, false, 0), // basePrice <= 0
                createItem("sucre_1kg", "Sucre 1kg", 900, 750, 3, 8, false, 0)
        )));

        mockMvc.perform(post(BASE_URL + "/catalogue/import")
                        .header("X-Vendor-Id", VENDOR_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.itemsImported").value(2))
                .andExpect(jsonPath("$.data.errors.length()").value(1))
                .andExpect(jsonPath("$.data.errors[0].articleId").value("article_invalide"));

        // 2 articles valides importés
        List<VendorCatalogue> all = vendorCatalogueRepository.findByVendorIdAndActiveTrue(VENDOR_ID);
        assertThat(all).hasSize(2);
    }

    // ──────────────────────── AC-5.4 : Oversell incohérent ────────────────────────

    @Test
    @DisplayName("AC-5.4: Oversell incohérent (allowOversell=true, maxOversellQty=0) — rejeté")
    void importWithInconsistentOversell() throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of("items", List.of(
                createItem("riz_25kg", "Riz 25kg", 12500, 11000, 8, 15, true, 0) // incohérent
        )));

        mockMvc.perform(post(BASE_URL + "/catalogue/import")
                        .header("X-Vendor-Id", VENDOR_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.itemsImported").value(0))
                .andExpect(jsonPath("$.data.errors.length()").value(1))
                .andExpect(jsonPath("$.data.errors[0].message").value(
                        "allowOversell=true nécessite maxOversellQty > 0"));
    }

    // ──────────────────────── AC-5.5 : Persona lock ────────────────────────

    @Test
    @DisplayName("AC-5.5: Persona lock — toneBaseline immutable après création (409 CONFLICT)")
    void personaToneBaselineIsLocked() throws Exception {
        // Création initiale
        String createPayload = objectMapper.writeValueAsString(Map.of(
                "vendorId", VENDOR_ID,
                "toneBaseline", "professional",
                "warmthLevelStreetMarket", 4,
                "warmthLevelB2b", 3,
                "warmthLevelYouth", 4,
                "negotiationTactics", List.of("scarcity", "loyalty")
        ));

        mockMvc.perform(post(BASE_URL + "/persona")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isOk());

        // Tentative de modification du toneBaseline
        String updatePayload = objectMapper.writeValueAsString(Map.of(
                "vendorId", VENDOR_ID,
                "toneBaseline", "friendly", // changement interdit
                "warmthLevelStreetMarket", 4,
                "warmthLevelB2b", 3,
                "warmthLevelYouth", 4,
                "negotiationTactics", List.of("scarcity")
        ));

        mockMvc.perform(post(BASE_URL + "/persona")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updatePayload))
                .andExpect(status().isConflict()) // 409
                .andExpect(jsonPath("$.error.code").value("PERSONA_TONE_LOCKED"));

        // Vérifier que le toneBaseline n'a pas changé
        VendorPersona persona = vendorPersonaRepository.findByVendorId(VENDOR_ID).orElseThrow();
        assertThat(persona.getToneBaseline()).isEqualTo("professional");
    }

    // ──────────────────────── AC-5.6 : Volume breakpoints invalides ────────────────────────

    @Test
    @DisplayName("AC-5.6: Volume breakpoints JSON invalide — rejeté avec message clair")
    void importWithInvalidVolumeBreakpoints() throws Exception {
        Map<String, Object> item = createItem("riz_25kg", "Riz 25kg", 12500, 11000, 8, 15, false, 0);
        item.put("volumeBreakpoints", "not-valid-json"); // JSON malformé

        String payload = objectMapper.writeValueAsString(Map.of("items", List.of(item)));

        mockMvc.perform(post(BASE_URL + "/catalogue/import")
                        .header("X-Vendor-Id", VENDOR_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.itemsImported").value(0))
                .andExpect(jsonPath("$.data.errors.length()").value(1))
                .andExpect(jsonPath("$.data.errors[0].message").value(
                        org.hamcrest.Matchers.containsString("JSON invalide")));
    }

    // ──────────────────────── AC-5.7 : GET persona ────────────────────────

    @Test
    @DisplayName("Validation basePrice < costPrice — rejeté")
    void basePriceLessThanCostPrice() throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of("items", List.of(
                createItem("riz_25kg", "Riz 25kg", 1000, 2000, 8, 15, false, 0) // base < cost
        )));

        mockMvc.perform(post(BASE_URL + "/catalogue/import")
                        .header("X-Vendor-Id", VENDOR_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.itemsImported").value(0))
                .andExpect(jsonPath("$.data.errors.length()").value(1))
                .andExpect(jsonPath("$.data.errors[0].message")
                        .value(org.hamcrest.Matchers.containsString("basePrice doit être >= costPrice")));
    }

    @Test
    @DisplayName("GET persona — 404 quand persona non configuré")
    void getPersonaNotFound() throws Exception {
        mockMvc.perform(get(BASE_URL + "/persona/" + VENDOR_ID)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("PERSONA_NOT_FOUND"));
    }

    // ──────────────────────── Helper ────────────────────────

    private Map<String, Object> createItem(String articleId, String articleName,
                                           int basePrice, int costPrice,
                                           int marginMin, int marginMax,
                                           boolean allowOversell, int maxOversellQty) {
        return Map.of(
                "articleId", articleId,
                "articleName", articleName,
                "basePrice", basePrice,
                "costPrice", costPrice,
                "marginMin", BigDecimal.valueOf(marginMin),
                "marginMax", BigDecimal.valueOf(marginMax),
                "allowOversell", allowOversell,
                "maxOversellQty", maxOversellQty
        );
    }
}
