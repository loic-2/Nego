package com.lepetitdumarche.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lepetitdumarche.domain.VendorCatalogue;
import com.lepetitdumarche.repository.VendorCatalogueRepository;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Story 1.3 — AC-1 : Test du logging discriminant Redis (T1.5).
 * Vérifie que les trois catégories d'erreur Redis génèrent les bons niveaux de log.
 * NFR-14 : aucune valeur de prix dans les messages de log.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PricingService - Redis Error Logging Discriminant (Story 1.3 AC-1)")
class PricingServiceRedisErrorTest {

    @Mock
    private VendorCatalogueRepository vendorCatalogueRepository;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ObjectMapper objectMapper;

    @InjectMocks
    private PricingService pricingService;

    private ListAppender<ILoggingEvent> listAppender;
    private Logger pricingServiceLogger;

    @BeforeEach
    void setUpLogCapture() {
        pricingServiceLogger = (Logger) LoggerFactory.getLogger(PricingService.class);
        listAppender = new ListAppender<>();
        listAppender.start();
        pricingServiceLogger.addAppender(listAppender);
    }

    @AfterEach
    void tearDownLogCapture() {
        pricingServiceLogger.detachAppender(listAppender);
    }

    @Test
    @DisplayName("Scénario 1 : Redis KO → WARN 'Redis unavailable' (circuit ouvert, attendu)")
    void givenRedisConnectionFailure_whenGetFromRedis_thenWarnLogEmittedAndFallback() {
        // GIVEN : Redis KO
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.get(anyString()))
                .thenThrow(new RedisConnectionFailureException("Connection refused"));

        // WHEN : appel calculatePrice → Redis KO → fallback DB
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue("v1", "a1"))
                .thenReturn(java.util.Optional.empty());

        // Prix non trouvé → ArticleNotFoundException, mais le log WARN doit avoir été émis
        try {
            pricingService.calculatePrice("v1", "a1", 1, "session-1");
        } catch (Exception ignored) { /* ArticleNotFoundException attendu */ }

        // THEN : log WARN "Redis unavailable"
        List<ILoggingEvent> warnLogs = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .filter(e -> e.getFormattedMessage().contains("Redis unavailable"))
                .toList();
        assertThat(warnLogs).as("Doit émettre WARN 'Redis unavailable' pour RedisConnectionFailureException").isNotEmpty();

        // NFR-14 : aucun log ne doit contenir une valeur numérique de prix
        listAppender.list.forEach(log ->
                assertThat(log.getFormattedMessage())
                        .as("NFR-14 : pas de prix dans les logs Redis error")
                        .doesNotMatch(Pattern.compile(".*\\d{3,}.*"))
        );

        // Aucun log ERROR ne doit exister (c'est un WARN normal)
        assertThat(listAppender.list.stream().filter(e -> e.getLevel() == Level.ERROR).toList())
                .as("RedisConnectionFailure NE DOIT PAS générer un ERROR (c'est attendu)")
                .isEmpty();
    }

    @Test
    @DisplayName("Scénario 2 : Schema mismatch Redis → ERROR 'schema mismatch' (diagnosticable)")
    void givenRedisSchemaMismatch_whenGetFromRedis_thenErrorLogEmitted() {
        // GIVEN : Redis retourne un objet incompatible (IllegalStateException)
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.get(anyString()))
                .thenThrow(new IllegalStateException("Cannot deserialize: @class mismatch"));

        // WHEN : appel calculatePrice → schema mismatch → fallback DB
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue("v1", "a1"))
                .thenReturn(java.util.Optional.empty());

        try {
            pricingService.calculatePrice("v1", "a1", 1, "session-1");
        } catch (Exception ignored) { /* ArticleNotFoundException attendu */ }

        // THEN : log ERROR "schema mismatch"
        List<ILoggingEvent> errorLogs = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.ERROR)
                .filter(e -> e.getFormattedMessage().contains("schema mismatch"))
                .toList();
        assertThat(errorLogs)
                .as("Doit émettre ERROR 'schema mismatch' pour IllegalStateException")
                .isNotEmpty();

        // Vérifier que le type est présent dans le message (diagnosticable)
        assertThat(errorLogs.get(0).getFormattedMessage())
                .as("Le message ERROR doit contenir le type d'exception")
                .contains("IllegalStateException");

        // NFR-14 : aucun prix dans les logs
        listAppender.list.forEach(log ->
                assertThat(log.getFormattedMessage())
                        .as("NFR-14 : pas de prix dans les logs Redis error")
                        .doesNotMatch(Pattern.compile(".*\\b\\d{4,}\\b.*"))
        );
    }

    @Test
    @DisplayName("Scénario 3 : Exception inattendue Redis → WARN avec type complet (catch générique)")
    void givenUnexpectedRedisException_whenGetFromRedis_thenWarnLogWithType() {
        // GIVEN : Exception inattendue (ni connexion, ni schema mismatch)
        ValueOperations<String, Object> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.get(anyString()))
                .thenThrow(new RuntimeException("Unexpected Redis error"));

        // WHEN : appel calculatePrice → exception générique → fallback DB
        when(vendorCatalogueRepository.findByVendorIdAndArticleIdAndActiveTrue("v1", "a1"))
                .thenReturn(java.util.Optional.empty());

        try {
            pricingService.calculatePrice("v1", "a1", 1, "session-1");
        } catch (Exception ignored) { /* ArticleNotFoundException attendu */ }

        // THEN : log WARN avec type d'exception dans le message
        List<ILoggingEvent> warnLogs = listAppender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .filter(e -> e.getFormattedMessage().contains("Redis read error"))
                .toList();
        assertThat(warnLogs)
                .as("Doit émettre WARN 'Redis read error' pour exception générique")
                .isNotEmpty();

        // Le type doit être présent (diagnosticable)
        assertThat(warnLogs.get(0).getFormattedMessage())
                .as("Le message WARN doit contenir le type d'exception")
                .contains("RuntimeException");

        // Aucun ERROR ne doit exister pour une exception générique
        assertThat(listAppender.list.stream().filter(e -> e.getLevel() == Level.ERROR).toList())
                .as("Exception générique NE DOIT PAS générer un ERROR")
                .isEmpty();

        // NFR-14 : aucun prix dans les logs
        listAppender.list.forEach(log ->
                assertThat(log.getFormattedMessage())
                        .as("NFR-14 : pas de prix dans les logs Redis error")
                        .doesNotMatch(Pattern.compile(".*\\b\\d{4,}\\b.*"))
        );
    }
}
