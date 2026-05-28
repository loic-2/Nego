package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.VendorPersona;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface VendorPersonaRepository extends JpaRepository<VendorPersona, Long> {
    Optional<VendorPersona> findByVendorId(String vendorId);
}
