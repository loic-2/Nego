package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.Conversation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ConversationRepository extends JpaRepository<Conversation, Long> {
    List<Conversation> findByClientIdAndVendorIdOrderByCreatedAtDesc(String clientId, String vendorId);
}
