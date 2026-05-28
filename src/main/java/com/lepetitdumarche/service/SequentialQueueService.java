package com.lepetitdumarche.service;

import com.lepetitdumarche.util.MaskingUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collections;
import java.util.UUID;

/**
 * SequentialQueueService — File d'attente séquentielle par client (H12, Story 2.6).
 *
 * Garantit qu'un seul workflow n8n est actif par (vendorId, clientId) à la fois.
 * Utilise un verrou distribué Redis avec SET NX + TTL.
 *
 * Architecture:
 * - Clé Redis: "queue:lock:{vendorId}:{clientId}"
 * - Valeur: UUID (identifiant unique du lock)
 * - TTL: 5 minutes (auto-expire si crash n8n)
 * - Release: script Lua atomique (GET + DEL avec vérification lockId)
 *
 * Dégradation graceful si Redis KO: pas de lock → passage parallèle autorisé.
 */
@Slf4j
@Service
public class SequentialQueueService {

    private static final String LOCK_KEY_PREFIX = "queue:lock:";
    private static final Duration LOCK_TTL = Duration.ofMinutes(5);
    private static final long LOCK_WAIT_TIMEOUT_MS = 10_000;
    private static final long POLL_INTERVAL_MS = 500;

    // Script Lua atomique: relâche le lock SEULEMENT si le lockId correspond
    private static final String RELEASE_SCRIPT = """
            if redis.call("GET", KEYS[1]) == ARGV[1] then
                return redis.call("DEL", KEYS[1])
            else
                return 0
            end""";

    private final RedisTemplate<String, String> redisTemplate;

    public SequentialQueueService(RedisTemplate<String, String> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * Tente d'acquérir un verrou séquentiel pour (vendorId, clientId).
     *
     * @param vendorId Identifiant du vendeur
     * @param clientId Identifiant du client (WhatsApp ID)
     * @return LockResult avec succès et lockId (UUID si acquis)
     */
    public LockResult tryLock(String vendorId, String clientId) {
        String key = buildLockKey(vendorId, clientId);
        String lockId = UUID.randomUUID().toString();

        try {
            Boolean acquired = redisTemplate.opsForValue()
                    .setIfAbsent(key, lockId, LOCK_TTL);

            if (Boolean.TRUE.equals(acquired)) {
                log.info("QUEUE_LOCK_ACQUIRED: vendorId={}, clientId={}",
                        vendorId, MaskingUtil.maskClientId(clientId));
                return LockResult.acquired(lockId);
            } else {
                Long ttl = redisTemplate.getExpire(key);
                long ttlSeconds = (ttl != null && ttl > 0) ? ttl : 0;
                log.info("QUEUE_LOCK_BUSY: vendorId={}, clientId={}, ttlRemaining={}s",
                        vendorId, MaskingUtil.maskClientId(clientId), ttlSeconds);
                return LockResult.busy(ttlSeconds);
            }
        } catch (Exception e) {
            log.warn("QUEUE_REDIS_DOWN: Redis unavailable for lock — allowing parallel processing. "
                    + "vendorId={}, clientId={}", vendorId, MaskingUtil.maskClientId(clientId), e);
            // Dégradation graceful: on retourne "acquis" pour ne pas bloquer le workflow
            return LockResult.acquired(lockId);
        }
    }

    /**
     * Tente d'acquérir un verrou avec attente (polling) jusqu'à LOCK_WAIT_TIMEOUT_MS.
     * Utilisé par n8n quand le lock est déjà pris.
     *
     * @param vendorId Identifiant du vendeur
     * @param clientId Identifiant du client
     * @return LockResult
     */
    public LockResult lockWithWait(String vendorId, String clientId) {
        long start = System.currentTimeMillis();
        long deadline = start + LOCK_WAIT_TIMEOUT_MS;

        while (System.currentTimeMillis() < deadline) {
            LockResult result = tryLock(vendorId, clientId);
            if (result.acquired()) {
                return result;
            }

            // Attendre avant de réessayer
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) break;
            long sleepMs = Math.min(POLL_INTERVAL_MS, remaining);
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return LockResult.busy(result.ttlRemainingSeconds());
            }
        }

        log.warn("QUEUE_LOCK_TIMEOUT: vendorId={}, clientId={}, waited={}ms",
                vendorId, MaskingUtil.maskClientId(clientId), LOCK_WAIT_TIMEOUT_MS);
        return LockResult.busy(0);
    }

    /**
     * Libère le verrou séquentiel si le lockId correspond.
     * Utilise un script Lua atomique pour éviter les race conditions.
     *
     * @param vendorId Identifiant du vendeur
     * @param clientId Identifiant du client
     * @param lockId   UUID du verrou à libérer
     * @return true si le lock a été libéré, false si mismatch
     */
    public boolean release(String vendorId, String clientId, String lockId) {
        if (lockId == null) {
            log.warn("QUEUE_RELEASE_NULL_LOCKID: vendorId={}, clientId={}",
                    vendorId, MaskingUtil.maskClientId(clientId));
            return false;
        }

        String key = buildLockKey(vendorId, clientId);

        try {
            DefaultRedisScript<Long> script = new DefaultRedisScript<>(RELEASE_SCRIPT, Long.class);
            Long result = redisTemplate.execute(script, Collections.singletonList(key), lockId);

            boolean released = Long.valueOf(1).equals(result);
            if (released) {
                log.info("QUEUE_LOCK_RELEASED: vendorId={}, clientId={}",
                        vendorId, MaskingUtil.maskClientId(clientId));
            } else {
                log.warn("QUEUE_LOCK_RELEASE_MISMATCH: vendorId={}, clientId={} — lock stolen or expired",
                        vendorId, MaskingUtil.maskClientId(clientId));
            }
            return released;
        } catch (Exception e) {
            log.warn("QUEUE_RELEASE_REDIS_DOWN: vendorId={}, clientId={}",
                    vendorId, MaskingUtil.maskClientId(clientId), e);
            // Si Redis KO, le lock va expirer tout seul (TTL)
            return true; // pas de blocage
        }
    }

    /**
     * Vérifie si un client a un verrou actif.
     */
    public boolean isLocked(String vendorId, String clientId) {
        String key = buildLockKey(vendorId, clientId);
        try {
            Boolean exists = redisTemplate.hasKey(key);
            return Boolean.TRUE.equals(exists);
        } catch (Exception e) {
            // Redis KO → pas de lock
            return false;
        }
    }

    /**
     * Retourne le TTL restant du lock (en secondes). 0 si pas de lock.
     */
    public long getLockTtl(String vendorId, String clientId) {
        String key = buildLockKey(vendorId, clientId);
        try {
            Long ttl = redisTemplate.getExpire(key);
            return (ttl != null && ttl > 0) ? ttl : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private String buildLockKey(String vendorId, String clientId) {
        return LOCK_KEY_PREFIX + vendorId + ":" + clientId;
    }

    /**
     * Résultat d'une tentative de lock.
     */
    public record LockResult(boolean acquired, String lockId, long ttlRemainingSeconds) {
        public static LockResult acquired(String lockId) {
            return new LockResult(true, lockId, 0);
        }

        public static LockResult busy(long ttlRemaining) {
            return new LockResult(false, null, ttlRemaining);
        }
    }
}
