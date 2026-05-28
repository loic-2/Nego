package com.lepetitdumarche.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * AdminSessionStatusResponse — Réponse pour GET /api/v1/admin/session/{vendorId}.
 * Indique l'état courant de la session admin du vendeur.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminSessionStatusResponse {

    private String sessionId;
    private String currentState;
    private LocalDateTime expiresAt;
    private boolean hasActiveSession;
}
