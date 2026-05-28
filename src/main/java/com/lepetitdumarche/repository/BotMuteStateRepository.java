package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.BotMuteState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * BotMuteStateRepository — accès données pour le Hybrid Handoff (FR-8, Story 2.1).
 */
@Repository
public interface BotMuteStateRepository extends JpaRepository<BotMuteState, Long> {

    /**
     * Lookup unique par couple vendeur-client.
     * Utilisé par isMuted() et setMuted().
     */
    Optional<BotMuteState> findByVendorIdAndClientId(String vendorId, String clientId);

    /**
     * Liste tous les clients actuellement mutés pour un vendeur.
     * Utile pour le dashboard/admin futur (Epic 3).
     */
    @Query("SELECT b FROM BotMuteState b WHERE b.vendorId = :vendorId AND b.muted = true")
    List<BotMuteState> findActiveMutesByVendorId(@Param("vendorId") String vendorId);
}
