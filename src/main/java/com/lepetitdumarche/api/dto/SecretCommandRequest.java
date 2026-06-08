package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO pour la détection de commandes secrètes (POST /api/v1/messages/secret-detect).
 * FR-10: Conversational Ops.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SecretCommandRequest {

    @NotBlank(message = "vendorId est requis")
    private String vendorId;

    @NotBlank(message = "phoneNumber est requis")
    private String phoneNumber;

    @NotBlank(message = "messageText est requis")
    private String messageText;
}
