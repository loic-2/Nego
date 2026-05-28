package com.lepetitdumarche.repository;

import com.lepetitdumarche.domain.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    List<Order> findByClientIdAndStatus(String clientId, String status);
    List<Order> findByVendorIdAndStatus(String vendorId, String status);
    List<Order> findByVendorIdOrderByOrderPlacedAtDesc(String vendorId);
}
