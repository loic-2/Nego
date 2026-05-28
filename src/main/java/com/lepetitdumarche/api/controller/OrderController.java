package com.lepetitdumarche.api.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * OrderController — STUB for Story 1.1.
 * Full implementation in Story 4.1: Order Capture + CaD lifecycle.
 *
 * Endpoints: POST /api/v1/orders, GET /api/v1/orders/{id}, PATCH /api/v1/orders/{id}/status
 */
@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    // TODO: Story 4.1 — Implement order lifecycle management
    // Inject: OrderRepository, NegotiationRepository, AuditLogRepository

    @PostMapping
    public ResponseEntity<Map<String, String>> createOrder(@RequestBody Map<String, Object> request) {
        return ResponseEntity.status(501)
                .body(Map.of("status", "NOT_IMPLEMENTED", "message", "Story 4.1 — Pending implementation"));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, String>> getOrder(@PathVariable Long id) {
        return ResponseEntity.status(501)
                .body(Map.of("status", "NOT_IMPLEMENTED", "message", "Story 4.1 — Pending implementation"));
    }
}
