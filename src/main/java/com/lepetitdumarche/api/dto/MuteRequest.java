package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * MuteRequest — DTO pour les endpoints POST /api/v1/mute/set et /clear.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MuteRequest {

    @NotBlank(message = "vendorId est requis")
    private String vendorId;

    @NotBlank(message = "clientId est requis")
    @Pattern(
        regexp = "^\\+[0-9]{10,15}@s\\.whatsapp\\.net$",
        message = "clientId doit être au format +237XXXXXXXXX@s.whatsapp.net"
    )
    private String clientId;
}
