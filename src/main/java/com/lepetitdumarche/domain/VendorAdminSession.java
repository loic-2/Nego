package com.lepetitdumarche.domain;

import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * VendorAdminSession — WhatsApp conversational admin state machine (ARCH-14, FR-20).
 * Created in Epic 1 as architectural foundation for Epic 3 (ARCH-14).
 * States defined and logic implemented in Epic 3 (Story 3.2).
 * Session timeout: 10 minutes of inactivity.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "vendor_admin_sessions")
public class VendorAdminSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", length = 100, nullable = false, unique = true)
    private String sessionId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vendor_id", nullable = false)
    private Vendor vendor;

    // State machine values defined in Epic 3:
    // MAIN_MENU | ADD_ARTICLE_STEP_1 | ADD_ARTICLE_STEP_2 | etc.
    @Column(name = "current_state", length = 50, nullable = false)
    private String currentState;

    // Serialized conversational context (JSONB for efficient querying in Epic 3)
    @Column(name = "context_data", columnDefinition = "JSONB")
    private String contextData;

    // Paramétrage du timeout de session (FR-20, ARCH-14). Défaut: 10 minutes.
    // Ajouté en Story 1.5 via Liquibase changeset 011-add-session-timeout.
    @Min(1)
    @Column(name = "session_timeout_minutes", nullable = false)
    private Integer sessionTimeoutMinutes = 10;

    // Session expires after 10min inactivity — Epic 3 enforces cleanup
    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Override
    public String toString() {
        return "VendorAdminSession{id=" + id + ", sessionId='" + sessionId + "', currentState='" + currentState + "', expiresAt=" + expiresAt + "}";
    }
}
