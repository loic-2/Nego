package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * OversellConfig — tracks committed oversell quantity per article (FR-19).
 * Created in Epic 1 as architectural foundation for Epic 3 (ARCH-14).
 * allow_oversell + max_oversell_qty live on VendorCatalogue (per article config).
 * This table tracks the running committed qty during active oversell operations.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "oversell_config",
        uniqueConstraints = @UniqueConstraint(name = "uq_oc_vendor_article",
                columnNames = {"vendor_id", "article_id"}))
public class OversellConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false)
    private Vendor vendor;

    @Column(name = "article_id", length = 100, nullable = false)
    private String articleId;

    // H15: Alert at 80% of max_oversell_qty — checked in Story 4.3
    @Column(name = "oversell_committed_qty", nullable = false)
    private Integer oversellCommittedQty = 0;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Override
    public String toString() {
        return "OversellConfig{id=" + id + ", articleId='" + articleId + "', oversellCommittedQty=" + oversellCommittedQty + "}";
    }
}
