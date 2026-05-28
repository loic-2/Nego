package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * NoRespondList — vendor-managed blacklist (FR-21).
 * Created in Epic 1 as architectural foundation for Epic 3 (ARCH-14).
 * Bot silently ignores messages from listed numbers (H17: cache invalidation <60s).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "no_respond_list",
        uniqueConstraints = @UniqueConstraint(name = "uq_nrl_vendor_phone",
                columnNames = {"vendor_id", "phone_number"}))
public class NoRespondList {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false)
    private Vendor vendor;

    @Column(name = "phone_number", length = 20, nullable = false)
    private String phoneNumber;

    @Column(name = "added_at", nullable = false, updatable = false)
    private LocalDateTime addedAt = LocalDateTime.now();

    // admin | system
    @Column(name = "added_by", length = 50)
    private String addedBy;

    // Raison optionnelle du blocage (FR-21) — ex: "spam", "impayé", "harcèlement"
    // Ajouté en Story 1.5 via Liquibase changeset 011-add-no-respond-reason.
    @Size(max = 200)
    @Column(name = "reason", length = 200)
    private String reason;

    @Override
    public String toString() {
        return "NoRespondList{id=" + id + ", phoneNumber='" + phoneNumber + "', addedBy='" + addedBy + "', reason='" + reason + "'}";
    }
}
