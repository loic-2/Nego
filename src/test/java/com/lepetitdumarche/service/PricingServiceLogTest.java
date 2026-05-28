package com.lepetitdumarche.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.exception.PriceCircuitBreakerException;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

/**
 * PricingServiceLogTest — NFR-14 : ZÉRO valeur de prix en clair dans les logs.
 *
 * Vérifie que PricingService ne loggue JAMAIS basePrice, suggestedPrice,
 * minAllowedPrice, maxDiscount sous forme numérique.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PricingServiceLogTest {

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

    private ListAppender<ILoggingEvent> listAppender;
    private Logger pricingLogger;

    // Pattern détectant des valeurs monétaires (entiers >= 3 chiffres)
    // Exclut des identifiants comme IDs courts, quantités (1-99), sessionId etc.
    // On cherche spécifiquement des grands entiers typiques de prix FCFA (>= 100)
    private static final Pattern PRICE_PATTERN = Pattern.compile("\\b[1-9]\\d{2,}\\b");

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);
        doNothing().when(valueOperations).set(anyString(), any(), any());

        // Attacher un ListAppender au logger de PricingService
        pricingLogger = (Logger) LoggerFactory.getLogger(PricingService.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        pricingLogger.addAppender(listAppender);
        pricingLogger.setLevel(Level.DEBUG);
    }

    @AfterEach
    void tearDown() {
        pricingLogger.detachAppender(listAppender);
    }

    @Test
    void noPriceValuesInLogs_whenPriceApproved() {
        // Arrange: basePrice=4500, suggestedPrice=4275 (5% discount), minAllowedPrice=4140 (8% margin)
        VendorCatalogue catalogue = buildCatalogue(4500, BigDecimal.valueOf(8.0),
                "[{\"qty\":25,\"discount\":5}]");
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(anyString(), anyString()))
                .thenReturn(Optional.of(catalogue));

        pricingService.calculatePrice("vendor-001", "riz-25kg", 25, null);

        assertNoNumericPriceInLogs(listAppender.list, "APPROVED flow");
    }

    @Test
    void noPriceValuesInLogs_whenCircuitBreakerTriggered() {
        // Arrange: basePrice=4000, margin=20%, discount=50% → suggestedPrice=2000 < minAllowedPrice=3200
        VendorCatalogue catalogue = buildCatalogue(4000, BigDecimal.valueOf(20.0),
                "[{\"qty\":1,\"discount\":50}]");
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(anyString(), anyString()))
                .thenReturn(Optional.of(catalogue));

        // Le circuit-breaker doit lever une exception SANS exposer les prix en log
        catchThrowable(() -> pricingService.calculatePrice("vendor-001", "riz-25kg", 1, null));

        assertNoNumericPriceInLogs(listAppender.list, "REJECTED/circuit-breaker flow");
    }

    @Test
    void noPriceValuesInLogs_whenArticleNotFound() {
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(anyString(), anyString()))
                .thenReturn(Optional.empty());

        catchThrowable(() -> pricingService.calculatePrice("vendor-001", "article-inconnu", 1, null));

        assertNoNumericPriceInLogs(listAppender.list, "ArticleNotFound flow");
    }

    @Test
    void noPriceValuesInLogs_whenRedisFallback() {
        // Simulate Redis returning null (fallback to DB)
        when(valueOperations.get(anyString())).thenReturn(null);
        VendorCatalogue catalogue = buildCatalogue(3500, BigDecimal.valueOf(8.0), null);
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue(anyString(), anyString()))
                .thenReturn(Optional.of(catalogue));

        pricingService.calculatePrice("vendor-001", "tomate-kg", 5, null);

        assertNoNumericPriceInLogs(listAppender.list, "Redis fallback flow");
    }

    private void assertNoNumericPriceInLogs(List<ILoggingEvent> events, String context) {
        List<String> suspiciousMessages = events.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(msg -> PRICE_PATTERN.matcher(msg).find())
                .toList();

        assertThat(suspiciousMessages)
                .as("NFR-14 VIOLATION: Price values found in logs during [%s]: %s",
                        context, suspiciousMessages)
                .isEmpty();
    }

    private VendorCatalogue buildCatalogue(int basePrice, BigDecimal marginMin,
                                           String volumeBreakpoints) {
        VendorCatalogue vc = new VendorCatalogue();
        vc.setBasePrice(basePrice);
        vc.setCostPrice((int) (basePrice * 0.7));
        vc.setMarginMin(marginMin);
        vc.setMarginMax(BigDecimal.valueOf(30.0));
        vc.setArticleId("riz-25kg");
        vc.setArticleName("Riz 25kg");
        vc.setVolumeBreakpoints(volumeBreakpoints);
        vc.setActive(true);
        return vc;
    }
}
