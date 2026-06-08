package com.lepetitdumarche.config;

import com.lepetitdumarche.repository.VendorAdminSessionRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.actuate.autoconfigure.metrics.MeterRegistryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Custom metrics configuration for Epic 3 validation gate (NFR-7, NFR-8).
 * Story 3.8 — Exposes business error counter and admin session gauge to Prometheus.
 */
@Configuration
public class MetricsConfig {

    @Bean
    public MeterRegistryCustomizer<MeterRegistry> metricsCommonTags() {
        return registry -> registry.config()
                .commonTags("application", "lepetitdumarche", "epic", "3");
    }

    /**
     * Compteur global des erreurs métier — incrémenté par {@link com.lepetitdumarche.exception.ApiExceptionHandler}.
     * Tag "type" = "business" pour les erreurs applicatives.
     */
    @Bean
    public Counter businessErrorCounter(MeterRegistry registry) {
        return Counter.builder("custom.errors.total")
                .description("Total des erreurs métier par type")
                .tag("type", "business")
                .register(registry);
    }

    /**
     * Jauge du nombre de sessions admin actives (état != EXPIRED).
     * Interroge la base de données pour une vue temps réel.
     */
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MetricsConfig.class);

    @Bean
    public Gauge adminSessionsGauge(MeterRegistry registry,
                                     VendorAdminSessionRepository sessionRepo) {
        return Gauge.builder("custom.admin.sessions.active",
                sessionRepo, repo -> {
                    try {
                        return repo.countByExpiresAtAfter(java.time.LocalDateTime.now());
                    } catch (Exception e) {
                        log.warn("ADMIN_SESSIONS_GAUGE_ERROR: cannot query session count", e);
                        return 0L;
                    }
                })
                .description("Sessions admin actives")
                .baseUnit("sessions")
                .register(registry);
    }
}
