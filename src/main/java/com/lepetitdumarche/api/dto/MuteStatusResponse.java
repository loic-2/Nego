package com.lepetitdumarche.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * MuteStatusResponse — DTO pour GET /api/v1/mute/check/{clientId}
 * et les réponses POST /set, /clear.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class MuteStatusResponse {

    private String vendorId;
    private String clientId;
    private boolean muted;

    // Présents uniquement si muted=true
    private LocalDateTime mutedAt;

    // Présents uniquement si muted=false (après clear)
    private LocalDateTime unmutedAt;

    // Message informatif optionnel
    private String message;
}
