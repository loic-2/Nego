package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * VendorPhoneNumber — future-proof one-to-many with Vendor.
 * MVP: 1 row per vendor (is_primary = true).
 * Phase 2: multiple numbers per vendor (multi-city or multi-line).
 * n8n looks up vendor_id via phone_number on every inbound WhatsApp message.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vendor_phone_numbers")
public class VendorPhoneNumber {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false)
    private Vendor vendor;

    @Column(name = "phone_number", length = 20, nullable = false, unique = true)
    private String phoneNumber;

    // e.g. "Yaoundé", "Principal", "Douala"
    @Column(name = "label", length = 50)
    private String label;

    @Column(name = "is_primary", nullable = false)
    private Boolean isPrimary = false;

    // ACTIVE | SUSPENDED
    @Column(name = "status", length = 20, nullable = false)
    private String status = "ACTIVE";

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Override
    public String toString() {
        return "VendorPhoneNumber{id=" + id + ", phoneNumber='" + phoneNumber + "', isPrimary=" + isPrimary + ", status='" + status + "'}";
    }
}
