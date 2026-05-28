package com.lepetitdumarche.service;

import com.lepetitdumarche.domain.BotMuteState;
import com.lepetitdumarche.repository.AuditLogRepository;
import com.lepetitdumarche.repository.BotMuteStateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.RedisTemplate;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * MuteStateServiceTest — Tests unitaires pour le service MuteState (Story 2.1).
 *
 * AC-8a à AC-8e : couverture complète du service, mock Redis et DB.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("MuteStateService — Tests Unitaires")
class MuteStateServiceTest {

    @Mock
    private BotMuteStateRepository botMuteStateRepository;

    @Mock
    private RedisTemplate<String, String> redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private AuditLogRepository auditLogRepository;

    @InjectMocks
    private MuteStateService muteStateService;

    private static final String VENDOR_ID = "vendor_001";
    private static final String CLIENT_ID = "+237670123456@s.whatsapp.net";

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    // ─── AC-8a : isMuted returns true from Redis cache ───

    @Test
    @DisplayName("AC-8a : isMuted retourne true depuis le cache Redis")
    void isMutedReturnsTrueFromRedisCache() {
        // Given: Redis contient "MUTED"
        when(valueOperations.get("mute:" + VENDOR_ID + ":" + CLIENT_ID))
                .thenReturn("MUTED");

        // When
        boolean result = muteStateService.isMuted(VENDOR_ID, CLIENT_ID);

        // Then: pas d'appel DB, retourne true
        assertThat(result).isTrue();
        verify(botMuteStateRepository, never()).findByVendorIdAndClientId(any(), any());
    }

    // ─── AC-8b : isMuted returns false from DB when Redis is empty ───

    @Test
    @DisplayName("AC-8b : isMuted retourne false depuis la DB quand Redis est vide")
    void isMutedReturnsFalseFromDatabaseWhenRedisIsEmpty() {
        // Given: Redis ne contient pas la clé
        when(valueOperations.get("mute:" + VENDOR_ID + ":" + CLIENT_ID))
                .thenReturn(null);

        // When
        boolean result = muteStateService.isMuted(VENDOR_ID, CLIENT_ID);

        // Then: Redis null → return false immédiatement (pas d'appel DB)
        assertThat(result).isFalse();
        verify(botMuteStateRepository, never()).findByVendorIdAndClientId(any(), any());
    }

    // ─── AC-8c : setMuted saves to Redis AND database ───

    @Test
    @DisplayName("AC-8c : setMuted sauvegarde dans Redis ET la base de données")
    void setMutedSavesToRedisAndDatabase() {
        // Given: pas de mute existant
        when(botMuteStateRepository.findByVendorIdAndClientId(VENDOR_ID, CLIENT_ID))
                .thenReturn(Optional.empty());
        when(botMuteStateRepository.save(any(BotMuteState.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        // When
        BotMuteState result = muteStateService.setMuted(VENDOR_ID, CLIENT_ID, "VENDOR_MANUAL");

        // Then
        assertThat(result).isNotNull();
        assertThat(result.isMuted()).isTrue();
        assertThat(result.getMutedBy()).isEqualTo("VENDOR_MANUAL");
        assertThat(result.getVendorId()).isEqualTo(VENDOR_ID);
        assertThat(result.getClientId()).isEqualTo(CLIENT_ID);

        // Redis SET appelé avec TTL 30 minutes
        verify(valueOperations).set(
                eq("mute:" + VENDOR_ID + ":" + CLIENT_ID),
                eq("MUTED"),
                eq(Duration.ofMinutes(30)));
        // DB save appelé
        verify(botMuteStateRepository).save(any(BotMuteState.class));
        // Audit log créé
        verify(auditLogRepository).save(any());
    }

    // ─── AC-8d : setMuted handles Redis failure gracefully ───

    @Test
    @DisplayName("AC-8d : setMuted gère la panne Redis sans propager l'exception")
    void setMutedHandlesRedisFailure() {
        // Given: Redis lance une exception
        when(botMuteStateRepository.findByVendorIdAndClientId(VENDOR_ID, CLIENT_ID))
                .thenReturn(Optional.empty());
        when(botMuteStateRepository.save(any(BotMuteState.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        doThrow(new RedisConnectionFailureException("Connection refused"))
                .when(valueOperations).set(anyString(), anyString(), any(Duration.class));

        // When: pas d'exception propagée
        BotMuteState result = muteStateService.setMuted(VENDOR_ID, CLIENT_ID, "VENDOR_MANUAL");

        // Then: mute state quand même sauvegardé en DB
        assertThat(result).isNotNull();
        assertThat(result.isMuted()).isTrue();
        verify(botMuteStateRepository).save(any(BotMuteState.class));
    }

    // ─── AC-8e : clearMute deletes Redis key ───

    @Test
    @DisplayName("AC-8e : clearMute supprime la clé Redis")
    void clearMuteDeletesRedisKey() {
        // Given: un mute existant en DB
        BotMuteState existing = new BotMuteState();
        existing.setId(1L);
        existing.setVendorId(VENDOR_ID);
        existing.setClientId(CLIENT_ID);
        existing.setMuted(true);
        existing.setMutedBy("VENDOR_MANUAL");

        when(botMuteStateRepository.findByVendorIdAndClientId(VENDOR_ID, CLIENT_ID))
                .thenReturn(Optional.of(existing));
        when(botMuteStateRepository.save(any(BotMuteState.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        when(redisTemplate.delete("mute:" + VENDOR_ID + ":" + CLIENT_ID))
                .thenReturn(true);

        // When
        BotMuteState result = muteStateService.clearMute(VENDOR_ID, CLIENT_ID, "SECRET_COMMAND");

        // Then
        assertThat(result).isNotNull();
        assertThat(result.isMuted()).isFalse();
        assertThat(result.getUnmutedBy()).isEqualTo("SECRET_COMMAND");

        // Redis DEL appelé
        verify(redisTemplate).delete("mute:" + VENDOR_ID + ":" + CLIENT_ID);
        verify(auditLogRepository).save(any());
    }

    // ─── Bonus: isMuted fallback DB quand Redis KO ───

    @Test
    @DisplayName("isMuted fallback DB quand Redis est KO")
    void isMutedFallbackToDatabaseWhenRedisIsDown() {
        // Given: Redis KO
        when(valueOperations.get(anyString()))
                .thenThrow(new RedisConnectionFailureException("Connection timeout"));
        // DB retourne un mute actif
        BotMuteState dbState = new BotMuteState();
        dbState.setMuted(true);
        when(botMuteStateRepository.findByVendorIdAndClientId(VENDOR_ID, CLIENT_ID))
                .thenReturn(Optional.of(dbState));

        // When
        boolean result = muteStateService.isMuted(VENDOR_ID, CLIENT_ID);

        // Then: fallback DB
        assertThat(result).isTrue();
        verify(botMuteStateRepository).findByVendorIdAndClientId(VENDOR_ID, CLIENT_ID);
    }

    // ─── Bonus: clearMute throws when no mute exists ───

    @Test
    @DisplayName("clearMute lève MuteStateNotFoundException si aucun mute n'existe")
    void clearMuteThrowsWhenNoMuteExists() {
        when(botMuteStateRepository.findByVendorIdAndClientId(VENDOR_ID, CLIENT_ID))
                .thenReturn(Optional.empty());

        assertThrows(com.lepetitdumarche.exception.MuteStateNotFoundException.class,
                () -> muteStateService.clearMute(VENDOR_ID, CLIENT_ID, "SECRET_COMMAND"));
    }

    // ─── Bonus: setMuted is idempotent ───

    @Test
    @DisplayName("setMuted est idempotent — double appel ne crée pas de doublon")
    void setMutedIsIdempotent() {
        // Given: un mute existe déjà
        BotMuteState existing = new BotMuteState();
        existing.setId(1L);
        existing.setVendorId(VENDOR_ID);
        existing.setClientId(CLIENT_ID);
        existing.setMuted(true);
        when(botMuteStateRepository.findByVendorIdAndClientId(VENDOR_ID, CLIENT_ID))
                .thenReturn(Optional.of(existing));
        when(botMuteStateRepository.save(any(BotMuteState.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        // When
        BotMuteState result = muteStateService.setMuted(VENDOR_ID, CLIENT_ID, "VENDOR_MANUAL");

        // Then: update l'existant, pas de nouvelle entité
        assertThat(result.getId()).isEqualTo(1L);
        verify(botMuteStateRepository, times(1)).save(existing);
    }
}
