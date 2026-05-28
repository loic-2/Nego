package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * VendorCatalogue — pricing source of truth (ARCH-1 Backend Authority).
 * Prices stored as INT (FCFA — no cents in Cameroonian market).
 *
 * NFR-14 CRITICAL: toString() MUST NOT expose base_price or cost_price.
 * These fields are never logged in plaintext.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vendor_catalogue",
        uniqueConstraints = @UniqueConstraint(name = "uq_vc_vendor_article",
                columnNames = {"vendor_id", "article_id"}))
public class VendorCatalogue {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false)
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Vendor vendor;

    @Column(name = "article_id", length = 100, nullable = false)
    private String articleId;

    @Column(name = "article_name", length = 100, nullable = false)
    private String articleName;

    // SENSITIVE — NFR-14: NEVER in plaintext logs
    @Column(name = "base_price", nullable = false)
    private Integer basePrice;

    // SENSITIVE — NFR-14: NEVER in plaintext logs
    @Column(name = "cost_price", nullable = false)
    private Integer costPrice;

    // margin in percentage: 8.0 = 8%
    @Column(name = "margin_min", precision = 5, scale = 2)
    private BigDecimal marginMin;

    @Column(name = "margin_max", precision = 5, scale = 2)
    private BigDecimal marginMax;

    @Column(name = "stock_quantity")
    private Integer stockQuantity;

    // JSON: [{"qty": 10, "discount": 2}, ...]
    @Column(name = "volume_breakpoints", columnDefinition = "JSON")
    @org.hibernate.annotations.ColumnTransformer(write = "?::json")
    private String volumeBreakpoints;

    // FR-19: oversell configuration per article
    @Column(name = "allow_oversell", nullable = false)
    private Boolean allowOversell = false;

    @Column(name = "max_oversell_qty", nullable = false)
    private Integer maxOversellQty = 0;

    @Column(name = "active", nullable = false)
    private Boolean active = true;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    /**
     * NFR-14: Prices EXCLUDED from toString() to prevent plaintext logging.
     * base_price, cost_price INTENTIONALLY OMITTED.
     */
    @Override
    public String toString() {
        return "VendorCatalogue{" +
                "id=" + id +
                ", articleId='" + articleId + '\'' +
                ", articleName='" + articleName + '\'' +
                ", allowOversell=" + allowOversell +
                ", active=" + active +
                // base_price, cost_price EXCLUDED — NFR-14
                '}';
    }
}
