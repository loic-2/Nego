package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.VendorNotificationSettings;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface VendorNotificationSettingsRepository extends JpaRepository<VendorNotificationSettings, Long> {

    Optional<VendorNotificationSettings> findByVendorId(String vendorId);
}
