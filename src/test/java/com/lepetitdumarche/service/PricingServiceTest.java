package com.lepetitdumarche.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.exception.ArticleNotFoundException;
import com.lepetitdumarche.exception.PriceCircuitBreakerException;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PricingServiceTest — 10 cas unitaires couvrant (AC-1, AC-2, AC-5, AC-6, AC-7).
 *
 * Tests sans infrastructure (mockés) — rapides, exécutables sans Docker.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PricingServiceTest {

    @Mock
    private VendorCatalogueRepository vendorCatalogueRepository;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ValueOperations<String, Object> valueOperations;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private PricingService pricingService;

    private static final String VENDOR_ID = "vendor-test-001";
    private static final String ARTICLE_ID = "riz-25kg";

    @BeforeEach
    void setUp() {
        // Redis toujours KO en tests unitaires → fallback DB systématique
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        doNothing().when(valueOperations).set(anyString(), any(), any());
    }

    // ── CAS 1 : Prix approuvé, quantité sous le premier breakpoint ──────────────
    @Test
    void calculatePrice_approved_noVolumeDiscount() {
        // qty=5 < premier breakpoint (10) → 0% discount
        VendorCatalogue catalogue = buildCatalogue(4000, BigDecimal.valueOf(8.0),
                "[{\"qty\":10,\"discount\":2},{\"qty\":25,\"discount\":5}]");
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(VENDOR_ID, ARTICLE_ID))
                .thenReturn(Optional.of(catalogue));

        PricingResult result = pricingService.calculatePrice(VENDOR_ID, ARTICLE_ID, 5, null);

        assertThat(result.suggestedPrice()).isEqualTo(4000);
        assertThat(result.minAllowedPrice()).isEqualTo((int) Math.ceil(4000 * 0.92)); // 3680
        assertThat(result.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);
        assertThat(result.isApproved()).isTrue();
    }

    // ── CAS 2 : Volume discount du premier breakpoint (qty=10) ──────────────────
    @Test
    void calculatePrice_approved_firstVolumeBreakpoint() {
        VendorCatalogue catalogue = buildCatalogue(4000, BigDecimal.valueOf(8.0),
                "[{\"qty\":10,\"discount\":2},{\"qty\":25,\"discount\":5}]");
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(VENDOR_ID, ARTICLE_ID))
                .thenReturn(Optional.of(catalogue));

        PricingResult result = pricingService.calculatePrice(VENDOR_ID, ARTICLE_ID, 10, null);

        // 4000 * (1 - 0.02) = 3920
        assertThat(result.suggestedPrice()).isEqualTo(3920);
        assertThat(result.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);
    }

    // ── CAS 3 : Volume discount du deuxième breakpoint (qty=25) ─────────────────
    @Test
    void calculatePrice_approved_secondVolumeBreakpoint() {
        VendorCatalogue catalogue = buildCatalogue(4000, BigDecimal.valueOf(8.0),
                "[{\"qty\":10,\"discount\":2},{\"qty\":25,\"discount\":5}]");
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(VENDOR_ID, ARTICLE_ID))
                .thenReturn(Optional.of(catalogue));

        PricingResult result = pricingService.calculatePrice(VENDOR_ID, ARTICLE_ID, 25, null);

        // 4000 * (1 - 0.05) = 3800
        assertThat(result.suggestedPrice()).isEqualTo(3800);
        assertThat(result.maxDiscount()).isEqualTo(3800 - (int) Math.ceil(4000 * 0.92));
        assertThat(result.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);
    }

    // ── CAS 4 : Volume discount pour qty > deuxième breakpoint (qty=50) ──────────
    @Test
    void calculatePrice_approved_quantityExceedsAllBreakpoints() {
        VendorCatalogue catalogue = buildCatalogue(4000, BigDecimal.valueOf(8.0),
                "[{\"qty\":10,\"discount\":2},{\"qty\":25,\"discount\":5}]");
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(VENDOR_ID, ARTICLE_ID))
                .thenReturn(Optional.of(catalogue));

        PricingResult result = pricingService.calculatePrice(VENDOR_ID, ARTICLE_ID, 50, null);

        // qty=50 → prend le max breakpoint applicable = 25 → 5% discount
        assertThat(result.suggestedPrice()).isEqualTo(3800);
    }

    // ── CAS 5 : Circuit-breaker — prix < marge minimale ────────────────────────
    @Test
    void calculatePrice_circuitBreaker_rejected() {
        // margin min = 20% → minAllowedPrice = 3200. Prix avec 50% discount = 2000 < 3200
        VendorCatalogue catalogue = buildCatalogue(4000, BigDecimal.valueOf(20.0),
                "[{\"qty\":1,\"discount\":50}]"); // 50% discount intentionnellement excessif
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(VENDOR_ID, ARTICLE_ID))
                .thenReturn(Optional.of(catalogue));

        assertThatThrownBy(() -> pricingService.calculatePrice(VENDOR_ID, ARTICLE_ID, 1, null))
                .isInstanceOf(PriceCircuitBreakerException.class)
                .satisfies(ex -> {
                    PriceCircuitBreakerException cbEx = (PriceCircuitBreakerException) ex;
                    assertThat(cbEx.getVendorId()).isEqualTo(VENDOR_ID);
                    assertThat(cbEx.getArticleId()).isEqualTo(ARTICLE_ID);
                    assertThat(cbEx.getMarginStatus()).isEqualTo("BELOW_MIN");
                });
    }

    // ── CAS 6 : Circuit-breaker — prix exactement à la limite (égal) ─────────────
    @Test
    void calculatePrice_priceExactlyAtMinimum_approved() {
        // basePrice=4000, margin=0% → minAllowedPrice=4000, suggestedPrice=4000
        VendorCatalogue catalogue = buildCatalogue(4000, BigDecimal.ZERO, null);
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(VENDOR_ID, ARTICLE_ID))
                .thenReturn(Optional.of(catalogue));

        // Pas d'exception — suggestedPrice == minAllowedPrice est autorisé
        PricingResult result = pricingService.calculatePrice(VENDOR_ID, ARTICLE_ID, 1, null);

        assertThat(result.suggestedPrice()).isEqualTo(4000);
        assertThat(result.marginStatus()).isEqualTo(PricingResult.WITHIN_RANGE);
    }

    // ── CAS 7 : ArticleNotFoundException — articleId null (Guard F-7) ────────────
    @Test
    void calculatePrice_nullArticleId_throwsNullPointerException() {
        assertThatThrownBy(() -> pricingService.calculatePrice(VENDOR_ID, null, 1, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("articleId must not be null");
    }

    // ── CAS 8 : ArticleNotFoundException — article introuvable en DB (F-10) ──────
    @Test
    void calculatePrice_articleNotFound_throwsArticleNotFoundException() {
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(VENDOR_ID, "article-inconnu"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> pricingService.calculatePrice(VENDOR_ID, "article-inconnu", 1, null))
                .isInstanceOf(ArticleNotFoundException.class)
                .satisfies(ex -> {
                    ArticleNotFoundException anfe = (ArticleNotFoundException) ex;
                    assertThat(anfe.getArticleId()).isEqualTo("article-inconnu");
                    assertThat(anfe.getVendorId()).isEqualTo(VENDOR_ID);
                });
    }

    // ── CAS 9 : volume_breakpoints JSON null → 0% discount ──────────────────────
    @Test
    void calculatePrice_nullBreakpoints_zeroDiscount() {
        VendorCatalogue catalogue = buildCatalogue(4000, BigDecimal.valueOf(8.0), null);
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(VENDOR_ID, ARTICLE_ID))
                .thenReturn(Optional.of(catalogue));

        PricingResult result = pricingService.calculatePrice(VENDOR_ID, ARTICLE_ID, 100, null);

        assertThat(result.suggestedPrice()).isEqualTo(4000); // 0% discount
    }

    // ── CAS 10 : resolveVolumeDiscount — JSON malformé → 0% discount (défense) ──
    @Test
    void resolveVolumeDiscount_malformedJson_returnsZero() {
        double discount = pricingService.resolveVolumeDiscount("{invalid-json}", 10);
        assertThat(discount).isEqualTo(0.0);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────────

    private VendorCatalogue buildCatalogue(int basePrice, BigDecimal marginMin,
                                           String volumeBreakpoints) {
        VendorCatalogue vc = new VendorCatalogue();
        vc.setBasePrice(basePrice);
        vc.setCostPrice((int) (basePrice * 0.7));
        vc.setMarginMin(marginMin);
        vc.setMarginMax(BigDecimal.valueOf(30.0));
        vc.setArticleId(ARTICLE_ID);
        vc.setArticleName("Riz 25kg");
        vc.setVolumeBreakpoints(volumeBreakpoints);
        vc.setActive(true);
        return vc;
    }
}
