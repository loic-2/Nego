package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * AuditLog — compliance audit trail (ARCH-13, NFR-14).
 * Records decision metadata only — NEVER actual price values.
 * Log schema: { clientId, articleId, decision, margin_status } — no prices.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "audit_log")
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // price_decision | order_created | order_updated | error | llm_fallback
    @Column(name = "action_type", length = 50, nullable = false)
    private String actionType;

    // negotiation | order | client | vendor
    @Column(name = "entity_type", length = 50)
    private String entityType;

    @Column(name = "entity_id")
    private Long entityId;

    @Column(name = "vendor_id", length = 50)
    private String vendorId;

    @Column(name = "client_id", length = 50)
    private String clientId;

    // APPROVED | REJECTED — NOT the actual price
    @Column(name = "decision", length = 20)
    private String decision;

    // WITHIN_RANGE | BELOW_MIN
    @Column(name = "margin_status", length = 20)
    private String marginStatus;

    // GEMINI | GROQ
    @Column(name = "llm_used", length = 20)
    private String llmUsed;

    @Column(name = "error_code", length = 50)
    private String errorCode;

    // Correlation ID across services (MDC)
    @Column(name = "request_id", length = 50)
    private String requestId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Override
    public String toString() {
        return "AuditLog{id=" + id + ", actionType='" + actionType + "', decision='" + decision + "', marginStatus='" + marginStatus + "', requestId='" + requestId + "'}";
    }
}
