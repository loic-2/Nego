package com.lepetitdumarche.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * AdminSessionResponse — Réponse pour POST /api/v1/admin/session/process.
 * Contient le message WhatsApp formaté à envoyer au vendeur.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminSessionResponse {

    private String sessionId;
    private String currentState;
    private String responseMessage;
    private boolean sessionExpired;
}
