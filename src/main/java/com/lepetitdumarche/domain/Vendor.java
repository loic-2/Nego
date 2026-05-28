package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Vendor entity — root aggregate for Le Petit du Marché.
 * MVP: single pilot vendor. Phase 2: multi-vendor support.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vendors")
public class Vendor {

    @Id
    @Column(name = "id", length = 50, nullable = false)
    private String id;

    @Column(name = "business_name", length = 100, nullable = false)
    private String businessName;

    @Column(name = "primary_city", length = 50, nullable = false)
    private String primaryCity;

    // JSON: ["Yaoundé", "Douala", ...]
    @Column(name = "service_cities", columnDefinition = "JSON")
    @org.hibernate.annotations.ColumnTransformer(write = "?::json")
    private String serviceCities;

    // ACTIVE | SUSPENDED | INACTIVE
    @Column(name = "status", length = 20, nullable = false)
    private String status = "ACTIVE";

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @OneToMany(mappedBy = "vendor", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<VendorPhoneNumber> phoneNumbers;

    @Override
    public String toString() {
        return "Vendor{id='" + id + "', businessName='" + businessName + "', primaryCity='" + primaryCity + "', status='" + status + "'}";
    }
}
