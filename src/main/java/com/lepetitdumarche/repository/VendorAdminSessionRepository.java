package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.VendorAdminSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface VendorAdminSessionRepository extends JpaRepository<VendorAdminSession, Long> {
    Optional<VendorAdminSession> findBySessionIdAndExpiresAtAfter(String sessionId, LocalDateTime now);
    Optional<VendorAdminSession> findByVendorIdAndExpiresAtAfter(String vendorId, LocalDateTime now);
    // Cleanup of expired sessions (Epic 3 scheduled task)
    List<VendorAdminSession> findByExpiresAtBefore(LocalDateTime now);

    /**
     * Story 3.8: Count sessions not yet expired (for custom.admin.sessions.active gauge).
     * A session is "active" when expiresAt is in the future.
     */
    long countByExpiresAtAfter(LocalDateTime now);
}
