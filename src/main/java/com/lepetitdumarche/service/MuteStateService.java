package com.lepetitdumarche.service;

import com.lepetitdumarche.domain.AuditLog;
import com.lepetitdumarche.domain.BotMuteState;
import com.lepetitdumarche.exception.MuteStateNotFoundException;
import com.lepetitdumarche.repository.AuditLogRepository;
import com.lepetitdumarche.repository.BotMuteStateRepository;
import com.lepetitdumarche.util.MaskingUtil;
import org.springframework.dao.DataIntegrityViolationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * MuteStateService — Gestion du Hybrid Handoff Mute State (FR-8, Story 2.1).
 *
 * Responsabilités :
 * 1. setMuted()   — Désactiver le bot pour un client (appelé par n8n quand fromMe=true)
 * 2. isMuted()    — Vérifier si le bot est muté pour un client (appelé par n8n avant envoi)
 * 3. clearMute()  — Réactiver le bot (appelé par commande secrète FR-10)
 *
 * Architecture :
 * - Redis fast-path (clé mute:{vendorId}:{clientId}, TTL 30min)
 * - PostgreSQL source de vérité + fallback
 * - Audit log pour chaque changement d'état
 *
 * Chaos hardening :
 * - H19 : Redis KO → fallback DB, log WARN
 * - H20 : TTL Redis 30min → auto-expiry si vendeur oublie de démuter
 * - H21 : @Transactional + verrou optimiste → race condition bot+vendor
 * - H22 : Double mute idempotent (update si existe, create si absent)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MuteStateService {

    private static final String REDIS_KEY_PREFIX = "mute:";
    private static final String MUTED_VALUE = "MUTED";
    private static final Duration REDIS_TTL = Duration.ofMinutes(30);

    private final BotMuteStateRepository botMuteStateRepository;
    private final RedisTemplate<String, String> redisTemplate;
    private final AuditLogRepository auditLogRepository;

    // ──────────────────────────────────────────────
    // setMuted — Désactiver le bot pour un client
    // ──────────────────────────────────────────────

    /**
     * Met le bot en état MUTED pour un client donné.
     * Appelé par n8n quand le vendeur envoie un message manuel (fromMe=true).
     *
     * @param vendorId identifiant du vendeur
     * @param clientId identifiant WhatsApp du client
     * @param mutedBy  source du mute ("VENDOR_MANUAL" ou "SYSTEM")
     * @return l'entité BotMuteState persistée
     */
    @Transactional
    public BotMuteState setMuted(String vendorId, String clientId, String mutedBy) {
        log.info("MUTE_SET: vendorId={}, clientId={}, mutedBy={}",
                vendorId, MaskingUtil.maskClientId(clientId), mutedBy);

        // 1. Find existing or create new — idempotent (H22)
        BotMuteState state;
        try {
            state = botMuteStateRepository
                    .findByVendorIdAndClientId(vendorId, clientId)
                    .orElseGet(() -> {
                        BotMuteState newState = new BotMuteState();
                        newState.setVendorId(vendorId);
                        newState.setClientId(clientId);
                        return newState;
                    });
        } catch (DataIntegrityViolationException e) {
            // P6: Race condition sur UNIQUE — réessayer le lookup (concurrent insert)
            log.warn("MUTE_SET: DataIntegrityViolation pour vendorId={}, clientId={} — retry",
                    vendorId, MaskingUtil.maskClientId(clientId));
            state = botMuteStateRepository
                    .findByVendorIdAndClientId(vendorId, clientId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Impossible de créer/récupérer l'état mute après conflit", e));
        }

        // 2. Update mute state
        state.setMuted(true);
        state.setMutedAt(LocalDateTime.now());
        state.setMutedBy(mutedBy);
        state.setUnmutedAt(null);
        state.setUnmutedBy(null);

        BotMuteState saved = botMuteStateRepository.save(state);

        // 3. Redis fast-path avec TTL 30min (H20: auto-expiry)
        try {
            String redisKey = buildRedisKey(vendorId, clientId);
            redisTemplate.opsForValue().set(redisKey, MUTED_VALUE, REDIS_TTL);
        } catch (RedisConnectionFailureException e) {
            // H19: Redis KO → fallback DB uniquement
        log.warn("MUTE_SET: Redis indisponible, mute state persiste en DB uniquement. "
                    + "vendorId={}, clientId={}", vendorId, MaskingUtil.maskClientId(clientId));
        }

        // 4. Audit log
        auditMuteEvent("MUTE_SET", vendorId, clientId, mutedBy, null);

        return saved;
    }

    // ──────────────────────────────────────────────
    // isMuted — Vérifier l'état de mute
    // ──────────────────────────────────────────────

    /**
     * Vérifie si le bot est actuellement muté pour un client.
     * Fast-path Redis (<5ms), fallback PostgreSQL (<100ms), fail-open (return false).
     *
     * @param vendorId identifiant du vendeur
     * @param clientId identifiant WhatsApp du client
     * @return true si le bot est muté (ne pas envoyer), false sinon
     */
    public boolean isMuted(String vendorId, String clientId) {
        // 1. Fast-path: Redis
        try {
            String redisKey = buildRedisKey(vendorId, clientId);
            String redisValue = redisTemplate.opsForValue().get(redisKey);
            if (MUTED_VALUE.equals(redisValue)) {
                return true;
            }
            // Si Redis répond mais clé absente → le mute a expiré ou n'existe pas
            if (redisValue == null) {
                return false;
            }
        } catch (RedisConnectionFailureException e) {
            // H19: Redis KO → fallback DB
            log.warn("MUTE_CHECK: Redis indisponible, fallback DB. vendorId={}, clientId={}",
                    vendorId, MaskingUtil.maskClientId(clientId));
            return checkMuteFromDatabase(vendorId, clientId);
        }

        // 2. Redis a répondu mais sans la clé → pas muté
        return false;
    }

    /**
     * Fallback DB pour isMuted() — utilisé quand Redis est KO.
     * Fail-open : si la DB est KO aussi, return false (le bot envoie le message).
     *
     * P3: Vérifie aussi que le mute n'a pas expiré (muted_at + 30min < now()).
     */
    private boolean checkMuteFromDatabase(String vendorId, String clientId) {
        try {
            return botMuteStateRepository
                    .findByVendorIdAndClientId(vendorId, clientId)
                    .map(state -> {
                        if (!state.isMuted()) return false;
                        // P3: Vérifier expiration du mute même en DB
                        if (state.getMutedAt() != null
                                && state.getMutedAt().plus(REDIS_TTL).isBefore(LocalDateTime.now())) {
                            log.info("MUTE_CHECK: Mute DB expiré (muted_at={}, now={}) pour vendorId={}, clientId={}",
                                    state.getMutedAt(), LocalDateTime.now(),
                                    vendorId, MaskingUtil.maskClientId(clientId));
                            return false;
                        }
                        return true;
                    })
                    .orElse(false);
        } catch (Exception e) {
            // Fail-open : mieux vaut un message en trop qu'un client ignoré
            log.error("MUTE_CHECK: DB également indisponible — fail-open (return false). "
                    + "vendorId={}, clientId={}", vendorId, MaskingUtil.maskClientId(clientId), e);
            return false;
        }
    }

    // ──────────────────────────────────────────────
    // clearMute — Réactiver le bot
    // ──────────────────────────────────────────────

    /**
     * Lève le mute pour un client.
     * Appelé par la commande secrète "continue" (FR-10) ou auto-expiry.
     *
     * @param vendorId   identifiant du vendeur
     * @param clientId   identifiant WhatsApp du client
     * @param unmutedBy  source du démutage ("SECRET_COMMAND" ou "AUTO_EXPIRY")
     * @return l'entité BotMuteState mise à jour
     * @throws MuteStateNotFoundException si aucun état de mute n'existe pour ce client
     */
    @Transactional
    public BotMuteState clearMute(String vendorId, String clientId, String unmutedBy) {
        log.info("MUTE_CLEAR: vendorId={}, clientId={}, unmutedBy={}",
                vendorId, MaskingUtil.maskClientId(clientId), unmutedBy);

        BotMuteState state = botMuteStateRepository
                .findByVendorIdAndClientId(vendorId, clientId)
                .orElseThrow(() -> new MuteStateNotFoundException(vendorId, clientId));

        // P5: Empêcher clear sur état déjà démuté
        if (!state.isMuted()) {
            log.warn("MUTE_CLEAR: Client déjà démuté vendorId={}, clientId={}",
                    vendorId, MaskingUtil.maskClientId(clientId));
            throw new MuteStateNotFoundException(vendorId, clientId);
        }

        state.setMuted(false);
        state.setUnmutedAt(LocalDateTime.now());
        state.setUnmutedBy(unmutedBy);

        BotMuteState saved = botMuteStateRepository.save(state);

        // Supprimer la clé Redis
        String redisKey = buildRedisKey(vendorId, clientId);
        try {
            redisTemplate.delete(redisKey);
        } catch (RedisConnectionFailureException e) {
            log.warn("MUTE_CLEAR: Redis indisponible, clé {} non supprimée. "
                    + "Le TTL naturel (30min) la supprimera.", redisKey);
        }

        // Audit log
        auditMuteEvent("MUTE_CLEAR", vendorId, clientId, null, unmutedBy);

        return saved;
    }

    // ──────────────────────────────────────────────
    // findActiveMutes — Liste des clients mutés
    // ──────────────────────────────────────────────

    /**
     * Retourne la liste des clients actuellement mutés pour un vendeur.
     * Utile pour le dashboard/admin futur (Epic 3).
     */
    public List<BotMuteState> findActiveMutes(String vendorId) {
        return botMuteStateRepository.findActiveMutesByVendorId(vendorId);
    }

    // ──────────────────────────────────────────────
    // clearMute (vendor-level) — FR-10 commande secrète
    // ──────────────────────────────────────────────

    /**
     * Démute explicitement le vendeur — supprime TOUS les états de mute actifs
     * pour ce vendeur (FR-10 : commande secrète "continue").
     *
     * Idempotent : si aucun mute actif, ne fait rien (pas d'erreur).
     *
     * @param vendorId identifiant du vendeur
     */
    @Transactional
    public void clearMute(String vendorId) {
        List<BotMuteState> activeMutes = botMuteStateRepository.findActiveMutesByVendorId(vendorId);

        if (activeMutes.isEmpty()) {
            log.info("MUTE_CLEAR_ALL: vendorId={}, no active mutes found (idempotent)", vendorId);
            return;
        }

        // Supprimer atomiquement tous les mutes via deleteAll (évite race condition
        // de la boucle save() individuelle — P3, E1)
        botMuteStateRepository.deleteAll(activeMutes);

        // Supprimer les clés Redis pour chaque client
        for (BotMuteState mute : activeMutes) {
            try {
                String redisKey = buildRedisKey(vendorId, mute.getClientId());
                redisTemplate.delete(redisKey);
            } catch (RedisConnectionFailureException e) {
                log.warn("MUTE_CLEAR_ALL: Redis indisponible pour clé {} (TTL naturel le fera)",
                        buildRedisKey(vendorId, mute.getClientId()));
            }
            auditMuteEvent("MUTE_CLEAR", vendorId, mute.getClientId(), null, "SECRET_COMMAND");
        }

        log.info("MUTE_CLEARED_BY_SECRET_COMMAND: vendorId={}, count={}", vendorId, activeMutes.size());
    }

    // ──────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────

    private String buildRedisKey(String vendorId, String clientId) {
        return REDIS_KEY_PREFIX + vendorId + ":" + clientId;
    }

    private void auditMuteEvent(String actionType, String vendorId, String clientId,
                                 String mutedBy, String unmutedBy) {
        try {
            AuditLog audit = new AuditLog();
            audit.setActionType(actionType);
            audit.setEntityType("bot_mute_state");
            audit.setVendorId(vendorId);
            audit.setClientId(MaskingUtil.maskClientId(clientId));
            audit.setDecision(mutedBy != null ? mutedBy : unmutedBy);
            audit.setMarginStatus(mutedBy != null ? "MUTED" : "UNMUTED");
            audit.setCreatedAt(LocalDateTime.now());
            auditLogRepository.save(audit);
        } catch (Exception e) {
            // F-6: si DB KO pour l'audit, on log seulement — ne pas bloquer l'opération
            log.warn("MUTE_AUDIT: échec d'écriture audit log. vendorId={}", vendorId, e);
        }
    }

    /**
     * Masque le numéro de téléphone dans les logs (NFR-14).
     * Format: +237XXXXX1234
     */
    public static String maskClientId(String clientId) {
        return MaskingUtil.maskClientId(clientId);
    }
}
