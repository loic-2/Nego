package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.NoRespondList;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface NoRespondListRepository extends JpaRepository<NoRespondList, Long> {
    // H17: Silence check on every inbound message
    Optional<NoRespondList> findByVendorIdAndPhoneNumber(String vendorId, String phoneNumber);
    boolean existsByVendorIdAndPhoneNumber(String vendorId, String phoneNumber);
}
