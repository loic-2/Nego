package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Conversation — FR-9 Universal Interaction History.
 * Every client message (text or voice) logged here for LLM context.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "conversations")
public class Conversation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "client_id", length = 50, nullable = false)
    private String clientId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false)
    private Vendor vendor;

    @Column(name = "phone_number", length = 20, nullable = false)
    private String phoneNumber;

    @Column(name = "message_text", columnDefinition = "TEXT")
    private String messageText;  // nullable: null = voice before STT, "" = empty text

    // text | voice
    @Column(name = "message_type", length = 10)
    private String messageType;

    // Camfranglais | Pidgin | Français
    @Column(name = "language_detected", length = 20)
    private String languageDetected;

    // inquiry | negotiation | confirmation | confusion | cancellation
    @Column(name = "intent_detected", length = 20)
    private String intentDetected;

    // street_market | b2b | youth
    @Column(name = "client_segment", length = 20)
    private String clientSegment;

    @Column(name = "article_mentioned", length = 100)
    private String articleMentioned;

    @Column(name = "quantity_requested")
    private Integer quantityRequested;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Override
    public String toString() {
        return "Conversation{id=" + id + ", clientId='" + clientId + "', intentDetected='" + intentDetected + "', languageDetected='" + languageDetected + "'}";
    }
}
