package com.lepetitdumarche.config;

import com.lepetitdumarche.service.AdminSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * SchedulingConfig — Tâches planifiées de maintenance.
 *
 * - cleanupExpiredAdminSessions : toutes les 60 secondes (AC-5).
 */
@Slf4j
@Configuration
@EnableScheduling
@RequiredArgsConstructor
public class SchedulingConfig {

    private final AdminSessionService adminSessionService;

    /**
     * Nettoie les sessions admin expirées toutes les 60 secondes.
     * Utilise l'index idx_vas_expires_at (Liquibase 008).
     */
    @Scheduled(fixedRate = 60000)
    public void cleanupExpiredAdminSessions() {
        try {
            int count = adminSessionService.cleanupExpiredSessions();
            if (count > 0) {
                log.debug("Scheduled admin session cleanup: {} sessions removed", count);
            }
        } catch (Exception e) {
            log.error("Failed to cleanup expired admin sessions", e);
        }
    }
}
