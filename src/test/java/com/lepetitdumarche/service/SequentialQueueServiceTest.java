package com.lepetitdumarche.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("SequentialQueueService")
class SequentialQueueServiceTest {

    @Mock
    private RedisTemplate<String, String> redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private SequentialQueueService queueService;

    @BeforeEach
    void setUp() {
        queueService = new SequentialQueueService(redisTemplate);
    }

    @Test
    @DisplayName("Should acquire lock")
    void shouldAcquireLock() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("queue:lock:vendor_001:+237670123456@s.whatsapp.net"),
                anyString(), eq(Duration.ofMinutes(5))))
                .thenReturn(true);

        SequentialQueueService.LockResult result = queueService.tryLock("vendor_001", "+237670123456@s.whatsapp.net");

        assertTrue(result.acquired());
        assertNotNull(result.lockId());
    }

    @Test
    @DisplayName("Should not acquire lock twice")
    void shouldNotAcquireLockTwice() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(eq("queue:lock:vendor_001:+237670123456@s.whatsapp.net"),
                anyString(), eq(Duration.ofMinutes(5))))
                .thenReturn(true)    // 1st call: success
                .thenReturn(false);  // 2nd call: already locked

        // 1st lock
        SequentialQueueService.LockResult first = queueService.tryLock("vendor_001", "+237670123456@s.whatsapp.net");
        assertTrue(first.acquired());

        // 2nd lock attempt
        when(redisTemplate.getExpire(anyString())).thenReturn(250L);
        SequentialQueueService.LockResult second = queueService.tryLock("vendor_001", "+237670123456@s.whatsapp.net");

        assertFalse(second.acquired());
        assertThat(second.ttlRemainingSeconds()).isEqualTo(250L);
    }

    @Test
    @DisplayName("Should release lock with matching lockId")
    void shouldReleaseLock() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        String lockKey = "queue:lock:vendor_001:+237670123456@s.whatsapp.net";

        when(valueOperations.setIfAbsent(eq(lockKey), anyString(), eq(Duration.ofMinutes(5))))
                .thenReturn(true);

        SequentialQueueService.LockResult lock = queueService.tryLock("vendor_001", "+237670123456@s.whatsapp.net");

        // Mock the Lua script execution: returns 1 (success)
        when(redisTemplate.execute(any(RedisScript.class),
                eq(java.util.Collections.singletonList(lockKey)),
                eq(lock.lockId())))
                .thenReturn(1L);

        boolean released = queueService.release("vendor_001", "+237670123456@s.whatsapp.net", lock.lockId());

        assertTrue(released);
    }

    @Test
    @DisplayName("Should not release with wrong lockId")
    void shouldNotReleaseWithWrongLockId() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        String lockKey = "queue:lock:vendor_001:+237670123456@s.whatsapp.net";

        when(valueOperations.setIfAbsent(eq(lockKey), anyString(), eq(Duration.ofMinutes(5))))
                .thenReturn(true);

        SequentialQueueService.LockResult lock = queueService.tryLock("vendor_001", "+237670123456@s.whatsapp.net");

        // Mock the Lua script: returns 0 (mismatch)
        when(redisTemplate.execute(any(RedisScript.class),
                eq(java.util.Collections.singletonList(lockKey)),
                eq("wrong-lock-id")))
                .thenReturn(0L);

        boolean released = queueService.release("vendor_001", "+237670123456@s.whatsapp.net", "wrong-lock-id");

        assertFalse(released);
    }

    @Test
    @DisplayName("Should check if locked")
    void shouldCheckIfLocked() {
        String lockKey = "queue:lock:vendor_001:+237670123456@s.whatsapp.net";

        when(redisTemplate.hasKey(lockKey)).thenReturn(true);

        assertTrue(queueService.isLocked("vendor_001", "+237670123456@s.whatsapp.net"));
    }

    @Test
    @DisplayName("Should return not locked when key absent")
    void shouldReturnNotLockedWhenKeyAbsent() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);

        assertFalse(queueService.isLocked("vendor_001", "+237670123456@s.whatsapp.net"));
    }

    @Test
    @DisplayName("Should return TTL for existing lock")
    void shouldReturnTtlForExistingLock() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        String lockKey = "queue:lock:vendor_001:+237670123456@s.whatsapp.net";

        when(valueOperations.setIfAbsent(eq(lockKey), anyString(), eq(Duration.ofMinutes(5))))
                .thenReturn(true);
        when(redisTemplate.getExpire(lockKey)).thenReturn(250L);

        queueService.tryLock("vendor_001", "+237670123456@s.whatsapp.net");

        long ttl = queueService.getLockTtl("vendor_001", "+237670123456@s.whatsapp.net");
        assertThat(ttl).isEqualTo(250L);
    }

    @Test
    @DisplayName("Should handle Redis KO gracefully — lock acquired (fail-open)")
    void shouldHandleRedisKoGracefully() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RuntimeException("Redis connection refused"));

        SequentialQueueService.LockResult result = queueService.tryLock("vendor_001", "+237670123456@s.whatsapp.net");

        // Fail-open: lock is acquired even though Redis is down
        assertTrue(result.acquired());
    }

    @Test
    @DisplayName("Should handle Redis KO on release gracefully")
    void shouldHandleRedisKoOnRelease() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString()))
                .thenThrow(new RuntimeException("Redis connection refused"));

        boolean released = queueService.release("vendor_001", "+237670123456@s.whatsapp.net", "some-lock-id");

        // Fail-open: assume released
        assertTrue(released);
    }

    @Test
    @DisplayName("Should handle null lockId on release")
    void shouldHandleNullLockIdOnRelease() {
        boolean released = queueService.release("vendor_001", "+237670123456@s.whatsapp.net", null);

        assertFalse(released);
    }
}
