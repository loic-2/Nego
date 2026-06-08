package com.lepetitdumarche.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO pour la réponse de détection de commande secrète (POST /api/v1/messages/secret-detect).
 * FR-10: Conversational Ops.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SecretCommandResponse {

    private boolean handled;
    private String commandType;    // "CONTINUE", "ADMIN_MENU", null
    private String responseMessage; // message WhatsApp à envoyer si handled=true
}
