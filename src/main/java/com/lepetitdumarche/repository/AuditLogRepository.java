package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    List<AuditLog> findByVendorIdAndClientIdOrderByCreatedAtDesc(String vendorId, String clientId);
    List<AuditLog> findByRequestId(String requestId);
}
