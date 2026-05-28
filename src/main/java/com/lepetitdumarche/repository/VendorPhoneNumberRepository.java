package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.VendorPhoneNumber;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface VendorPhoneNumberRepository extends JpaRepository<VendorPhoneNumber, Long> {
    // Critical: n8n looks up vendor by inbound WhatsApp phone number
    Optional<VendorPhoneNumber> findByPhoneNumberAndStatus(String phoneNumber, String status);
    Optional<VendorPhoneNumber> findByVendorIdAndIsPrimaryTrue(String vendorId);
}
