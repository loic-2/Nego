package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * VendorMessage — Messages envoyés par le vendeur (fromMe=true dans WhatsApp).
 * Story 2.6 — FR-9 Universal Interaction History.
 *
 * Fusionné avec conversations + negotiations pour construire l'historique complet
 * formaté pour le LLM (InteractionHistoryService).
 *
 * NFR-14 CRITICAL: toString() MUST NOT include message_text.
 * Le contenu des messages vendeur contient des prix réels négociés.
 * Seulement message_text_hash (SHA-256) autorisé pour le debug.
 *
 * Les données seront alimentées par Epic 3 (webhook WhatsApp fromMe=true).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vendor_messages")
public class VendorMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conversation_id", nullable = false)
    private Conversation conversation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false)
    private Vendor vendor;

    @Column(name = "client_id", length = 50, nullable = false)
    private String clientId;

    // SENSITIVE — NFR-14: JAMAIS en clair dans les logs
    @Column(name = "message_text", columnDefinition = "TEXT")
    private String messageText;

    @Column(name = "message_type", length = 10)
    private String messageType;

    @Column(name = "is_from_me")
    private Boolean isFromMe = true;

    @Column(name = "whatsapp_message_id", length = 100)
    private String whatsappMessageId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    /**
     * NFR-14: message_text INTENTIONALLY EXCLUDED from toString().
     */
    @Override
    public String toString() {
        return "VendorMessage{" +
                "id=" + id +
                ", conversationId=" + (conversation != null ? conversation.getId() : null) +
                ", vendorId='" + (vendor != null ? vendor.getId() : null) + '\'' +
                ", clientId='" + clientId + '\'' +
                ", messageType='" + messageType + '\'' +
                ", isFromMe=" + isFromMe +
                ", whatsappMessageId='" + whatsappMessageId + '\'' +
                '}';
    }
}
