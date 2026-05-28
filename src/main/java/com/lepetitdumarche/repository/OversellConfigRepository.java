package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.OversellConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface OversellConfigRepository extends JpaRepository<OversellConfig, Long> {
    Optional<OversellConfig> findByVendorIdAndArticleId(String vendorId, String articleId);
}
