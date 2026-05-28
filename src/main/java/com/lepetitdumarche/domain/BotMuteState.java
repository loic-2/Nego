package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * BotMuteState — Hybrid Handoff Mute State (FR-8, Story 2.1).
 *
 * Persiste l'état de mute par couple vendeur-client.
 * Quand le vendeur intervient manuellement auprès d'un client,
 * le bot est mis en MUTED pour ce client — aucun message automatique
 * ne sera envoyé tant que le mute n'est pas levé.
 *
 * Redis fast-path (TTL 30min) : clé mute:{vendorId}:{clientId}
 * PostgreSQL source de vérité pour l'audit et le fallback.
 *
 * Contrainte UNIQUE(vendor_id, client_id) au niveau DB.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "bot_mute_state",
       uniqueConstraints = @UniqueConstraint(columnNames = {"vendor_id", "client_id"}))
public class BotMuteState {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "vendor_id", length = 100, nullable = false)
    private String vendorId;

    @Column(name = "client_id", length = 100, nullable = false)
    private String clientId;

    @Column(name = "muted", nullable = false)
    private boolean muted = false;

    @Column(name = "muted_at")
    private LocalDateTime mutedAt;

    @Column(name = "muted_by", length = 50)
    private String mutedBy;

    @Column(name = "unmuted_at")
    private LocalDateTime unmutedAt;

    @Column(name = "unmuted_by", length = 50)
    private String unmutedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
