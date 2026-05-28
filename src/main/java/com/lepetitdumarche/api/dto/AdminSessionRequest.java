package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * AdminSessionRequest — Payload pour POST /api/v1/admin/session/process.
 * Reçu depuis n8n après filtrage des messages admin WhatsApp.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminSessionRequest {

    @NotBlank(message = "vendorPhone est requis")
    private String vendorPhone;

    @NotBlank(message = "vendorId est requis")
    private String vendorId;

    @NotBlank(message = "messageText est requis")
    private String messageText;
}
