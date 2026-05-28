package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * VendorPersona — LLM tone configuration per vendor.
 * Warmth levels 1-5 per client segment (street_market, b2b, youth).
 * One persona per vendor (unique constraint on vendor_id).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vendor_personas")
public class VendorPersona {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false, unique = true)
    private Vendor vendor;

    // professional | friendly | aggressive
    @Column(name = "tone_baseline", length = 20)
    private String toneBaseline;

    // 1=cold ... 5=very warm
    @Column(name = "warmth_level_street_market")
    private Integer warmthLevelStreetMarket;

    @Column(name = "warmth_level_b2b")
    private Integer warmthLevelB2b;

    @Column(name = "warmth_level_youth")
    private Integer warmthLevelYouth;

    // JSON: ["scarcity", "loyalty", "alternatives"]
    @Column(name = "negotiation_tactics", columnDefinition = "JSON")
    @org.hibernate.annotations.ColumnTransformer(write = "?::json")
    private String negotiationTactics;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Override
    public String toString() {
        return "VendorPersona{id=" + id + ", toneBaseline='" + toneBaseline + "', warmthLevelStreetMarket=" + warmthLevelStreetMarket + "}";
    }
}
