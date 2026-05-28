package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.Negotiation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NegotiationRepository extends JpaRepository<Negotiation, Long> {
    List<Negotiation> findByVendorIdOrderByCreatedAtDesc(String vendorId);
    List<Negotiation> findByClientIdOrderByCreatedAtDesc(String clientId);

    /** Story 2.6: Récupère les négociations liées à une conversation, triées par date. */
    List<Negotiation> findByConversationIdOrderByCreatedAtAsc(Long conversationId);

    /** P8: Batch-load negotiations for multiple conversation IDs (N+1 fix). */
    List<Negotiation> findByConversationIdInOrderByCreatedAtAsc(List<Long> conversationIds);
}
