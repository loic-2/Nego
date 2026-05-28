package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * Order — CaD lifecycle tracking (FR-12, FR-13).
 * Status lifecycle: PENDING → DELIVERED → COMPLETED | CANCELLED
 *
 * NFR-14: agreed_price excluded from toString() — never logged in plaintext.
 * NFR-10: Zero data loss — pessimistic lock enforced in Story 1.4 (PricingService).
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "negotiation_id", nullable = false)
    private Negotiation negotiation;

    @Column(name = "client_id", length = 50, nullable = false)
    private String clientId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false)
    private Vendor vendor;

    @Column(name = "article_id", length = 100, nullable = false)
    private String articleId;

    @Column(name = "quantity", nullable = false)
    private Integer quantity;

    // SENSITIVE — NFR-14: NEVER in plaintext logs
    @Column(name = "agreed_price", nullable = false)
    private Integer agreedPrice;

    // SENSITIVE — NFR-14: NEVER in plaintext logs
    @Column(name = "total_amount", nullable = false)
    private Integer totalAmount;

    @Column(name = "delivery_address", columnDefinition = "TEXT", nullable = false)
    private String deliveryAddress;

    // FR-15: Multi-city routing
    @Column(name = "delivery_city", length = 50, nullable = false)
    private String deliveryCity;

    // same_day | next_day
    @Column(name = "delivery_preference", length = 20)
    private String deliveryPreference;

    // PENDING | DELIVERED | COMPLETED | CANCELLED
    @Column(name = "status", length = 20, nullable = false)
    private String status = "PENDING";

    @Column(name = "order_placed_at", nullable = false, updatable = false)
    private LocalDateTime orderPlacedAt = LocalDateTime.now();

    @Column(name = "delivery_date")
    private LocalDateTime deliveryDate;

    @Column(name = "completion_date")
    private LocalDateTime completionDate;

    /**
     * NFR-14: agreed_price, total_amount EXCLUDED — never logged in plaintext.
     */
    @Override
    public String toString() {
        return "Order{" +
                "id=" + id +
                ", clientId='" + clientId + '\'' +
                ", articleId='" + articleId + '\'' +
                ", quantity=" + quantity +
                ", deliveryCity='" + deliveryCity + '\'' +
                ", status='" + status + '\'' +
                // agreed_price, total_amount EXCLUDED — NFR-14
                '}';
    }
}
