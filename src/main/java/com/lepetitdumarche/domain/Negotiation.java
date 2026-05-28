package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Negotiation — pricing decision record.
 * Prices stored as INT (FCFA). Backend Authority (ARCH-1).
 *
 * NFR-14 CRITICAL: toString() MUST NOT include any price fields.
 * base_price, suggested_price, min_allowed_price, max_discount EXCLUDED.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "negotiations")
public class Negotiation {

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

    @Column(name = "article_id", length = 100, nullable = false)
    private String articleId;

    @Column(name = "quantity_requested", nullable = false)
    private Integer quantityRequested;

    // SENSITIVE — NFR-14: NEVER in plaintext logs
    @Column(name = "base_price", nullable = false)
    private Integer basePrice;

    // SENSITIVE — NFR-14: NEVER in plaintext logs
    @Column(name = "suggested_price", nullable = false)
    private Integer suggestedPrice;

    // SENSITIVE — NFR-14: NEVER in plaintext logs
    @Column(name = "min_allowed_price", nullable = false)
    private Integer minAllowedPrice;

    // SENSITIVE — NFR-14: NEVER in plaintext logs
    @Column(name = "max_discount", nullable = false)
    private Integer maxDiscount;

    // APPROVED | REJECTED
    @Column(name = "pricing_decision", length = 20)
    private String pricingDecision;

    // WITHIN_RANGE | BELOW_MIN
    @Column(name = "margin_status", length = 20)
    private String marginStatus;

    // GEMINI | GROQ
    @Column(name = "llm_used", length = 20)
    private String llmUsed;

    @Column(name = "llm_response", columnDefinition = "TEXT")
    private String llmResponse;

    // 1=cold ... 5=very warm
    @Column(name = "warmth_level")
    private Integer warmthLevel;

    @Column(name = "confidence_score", precision = 3, scale = 2)
    private BigDecimal confidenceScore;

    @Column(name = "variable_delay_seconds")
    private Integer variableDelaySeconds;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    /**
     * NFR-14: Price fields INTENTIONALLY EXCLUDED from toString().
     * base_price, suggested_price, min_allowed_price, max_discount never logged.
     */
    @Override
    public String toString() {
        return "Negotiation{" +
                "id=" + id +
                ", clientId='" + clientId + '\'' +
                ", articleId='" + articleId + '\'' +
                ", quantityRequested=" + quantityRequested +
                ", pricingDecision='" + pricingDecision + '\'' +
                ", marginStatus='" + marginStatus + '\'' +
                ", llmUsed='" + llmUsed + '\'' +
                // base_price, suggested_price, min_allowed_price, max_discount EXCLUDED — NFR-14
                '}';
    }
}
