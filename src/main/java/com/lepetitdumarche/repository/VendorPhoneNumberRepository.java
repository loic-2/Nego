package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.VendorPhoneNumber;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface VendorPhoneNumberRepository extends JpaRepository<VendorPhoneNumber, Long> {
    // Critical: n8n looks up vendor by inbound WhatsApp phone number
    Optional<VendorPhoneNumber> findByPhoneNumberAndStatus(String phoneNumber, String status);
    Optional<VendorPhoneNumber> findByVendorIdAndIsPrimaryTrue(String vendorId);
    // Story 3.7: Find all phone numbers for a vendor (FR-10 secret commands)
    List<VendorPhoneNumber> findByVendorId(String vendorId);
    // Admin session: check if phone belongs to vendor
    Optional<VendorPhoneNumber> findByVendorIdAndPhoneNumber(String vendorId, String phoneNumber);
}
