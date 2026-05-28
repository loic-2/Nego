package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * ClientProfile — buyer tracking entity.
 * Segment drives LLM warmth level (street_market | b2b | youth).
 * Trust score used for loyalty bonuses in negotiation.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "client_profiles")
public class ClientProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "phone_number", length = 20, nullable = false, unique = true)
    private String phoneNumber;

    @Column(name = "client_id", length = 50, nullable = false, unique = true)
    private String clientId;

    // street_market | b2b | youth
    @Column(name = "segment", length = 20)
    private String segment;

    // 0.0 to 10.0
    @Column(name = "trust_score", precision = 3, scale = 1, nullable = false)
    private BigDecimal trustScore = BigDecimal.ZERO;

    @Column(name = "total_orders", nullable = false)
    private Integer totalOrders = 0;

    @Column(name = "successful_orders", nullable = false)
    private Integer successfulOrders = 0;

    @Column(name = "last_interaction")
    private LocalDateTime lastInteraction;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Override
    public String toString() {
        return "ClientProfile{id=" + id + ", clientId='" + clientId + "', segment='" + segment + "', trustScore=" + trustScore + "}";
    }
}
