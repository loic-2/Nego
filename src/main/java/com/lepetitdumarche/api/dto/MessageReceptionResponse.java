package com.lepetitdumarche.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * MessageReceptionResponse — DTO de réponse pour POST /api/v1/messages/receive.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageReceptionResponse {

    private Long conversationId;
    private String clientId;  // toujours retourné, même en succès
    private boolean received;
    private boolean blocked;
    private String message;
}
