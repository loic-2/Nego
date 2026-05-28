package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * MessageReceptionRequest — DTO pour POST /api/v1/messages/receive.
 *
 * Reçoit le payload du n8n après réception d'un message WhatsApp
 * (texte ou voice note transcrite par STT).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageReceptionRequest {

    @NotBlank(message = "clientId est requis")
    @Size(max = 100, message = "clientId ne doit pas dépasser 100 caractères")
    @Pattern(regexp = "^\\+[0-9]{10,15}@s\\.whatsapp\\.net$",
            message = "clientId doit être au format +237XXXXXXXXX@s.whatsapp.net")
    private String clientId;

    @NotBlank(message = "vendorId est requis")
    @Size(max = 50, message = "vendorId ne doit pas dépasser 50 caractères")
    private String vendorId;

    @NotBlank(message = "phoneNumber est requis")
    @Size(max = 20, message = "phoneNumber ne doit pas dépasser 20 caractères")
    @Pattern(regexp = "^\\+[0-9]{10,15}$",
            message = "phoneNumber doit être au format E.164 (+237XXXXXXXXX)")
    private String phoneNumber;

    @Size(max = 5000, message = "messageText ne doit pas dépasser 5000 caractères")
    private String messageText;  // nullable: null = voice avant STT, "" = texte vide

    @NotBlank(message = "messageType est requis")
    @Pattern(regexp = "^(text|voice)$",
            message = "messageType doit être 'text' ou 'voice'")
    private String messageType;

    @Size(max = 500, message = "mediaUrl ne doit pas dépasser 500 caractères")
    private String mediaUrl;

    @Size(max = 100, message = "mediaMimeType ne doit pas dépasser 100 caractères")
    private String mediaMimeType;

    @Size(max = 30, message = "timestamp ne doit pas dépasser 30 caractères")
    private String timestamp;
}
