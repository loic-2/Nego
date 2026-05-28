package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.ClientProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ClientProfileRepository extends JpaRepository<ClientProfile, Long> {
    Optional<ClientProfile> findByPhoneNumber(String phoneNumber);
    Optional<ClientProfile> findByClientId(String clientId);
}
