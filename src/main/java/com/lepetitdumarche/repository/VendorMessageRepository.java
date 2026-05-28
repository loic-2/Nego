package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.VendorMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Repository pour vendor_messages — Story 2.6 (FR-9, H12).
 *
 * Les messages vendeur sont fusionnés avec conversations + negotiations
 * pour construire l'historique complet formaté pour le LLM.
 */
@Repository
public interface VendorMessageRepository extends JpaRepository<VendorMessage, Long> {

    /**
     * Récupère les messages vendeur pour une conversation, triés par timestamp.
     * Utilisé par InteractionHistoryService.getHistory().
     */
    List<VendorMessage> findByConversationIdOrderByCreatedAtAsc(Long conversationId);

    /**
     * Vérifie si un message WhatsApp a déjà été enregistré (déduplication).
     */
    boolean existsByWhatsappMessageId(String whatsappMessageId);

    /**
     * P8: Batch-load vendor messages for multiple conversation IDs (N+1 fix).
     */
    List<VendorMessage> findByConversationIdInOrderByCreatedAtAsc(List<Long> conversationIds);
}
