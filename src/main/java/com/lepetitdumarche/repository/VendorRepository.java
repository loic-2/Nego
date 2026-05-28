package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.Vendor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface VendorRepository extends JpaRepository<Vendor, String> {
    Optional<Vendor> findByIdAndStatus(String id, String status);
}
