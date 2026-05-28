package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.ApiResponse;
import com.lepetitdumarche.api.dto.MuteRequest;
import com.lepetitdumarche.api.dto.MuteStatusResponse;
import com.lepetitdumarche.exception.MuteStateNotFoundException;
import com.lepetitdumarche.service.MuteStateService;
import com.lepetitdumarche.util.MaskingUtil;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.validation.annotation.Validated;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * MuteController — Hybrid Handoff Mute State endpoints (FR-8, Story 2.1).
 *
 * POST /api/v1/mute/set          — Mettre le bot en MUTED pour un client
 * GET  /api/v1/mute/check/{id}   — Vérifier l'état de mute (appelé par n8n avant envoi)
 * POST /api/v1/mute/clear        — Réactiver le bot (appelé par commande secrète FR-10)
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/mute")
@RequiredArgsConstructor
@Validated
public class MuteController {

    private final MuteStateService muteStateService;

    /**
     * POST /api/v1/mute/set
     *
     * Appelé par n8n quand le vendeur envoie un message manuel (fromMe=true).
     * Met le bot en état MUTED pour ce client.
     *
     * Request: { vendorId, clientId }
     * Response 200: MuteStatusResponse avec muted=true, mutedAt
     * Response 400: INVALID_CLIENT_ID_FORMAT (validé par @Valid)
     */
    @PostMapping("/set")
    public ResponseEntity<ApiResponse<MuteStatusResponse>> setMute(
            @Valid @RequestBody MuteRequest request) {

        String requestId = MDC.get("requestId");
        log.info("POST /mute/set: vendorId={}, clientId={}, requestId={}",
                request.getVendorId(), MaskingUtil.maskClientId(request.getClientId()), requestId);

        var state = muteStateService.setMuted(
                request.getVendorId(),
                request.getClientId(),
                "VENDOR_MANUAL");

        MuteStatusResponse response = MuteStatusResponse.builder()
                .vendorId(state.getVendorId())
                .clientId(state.getClientId())
                .muted(true)
                .mutedAt(state.getMutedAt())
                .message("Bot désactivé pour ce client. Le vendeur prend le relais.")
                .build();

        return ResponseEntity.ok(ApiResponse.success(response, requestId));
    }

    /**
     * GET /api/v1/mute/check/{clientId}
     *
     * Appelé par n8n APRÈS le délai variable et AVANT l'envoi WhatsApp.
     * Vérifie si le bot est muté pour ce client.
     *
     * Path variable: clientId (URL-encodé)
     * Query param: vendorId (défaut: vendor_001 pour MVP single-vendor)
     *
     * Response 200: MuteStatusResponse avec muted=true|false
     */
    @GetMapping("/check/{clientId}")
    public ResponseEntity<ApiResponse<MuteStatusResponse>> checkMute(
            @PathVariable
            @Pattern(regexp = "^\\+[0-9]{10,15}@s\\.whatsapp\\.net$",
                     message = "clientId doit être au format +237XXXXXXXXX@s.whatsapp.net")
            String clientId,
            @RequestParam(defaultValue = "vendor_001") String vendorId) {

        String requestId = MDC.get("requestId");
        boolean muted = muteStateService.isMuted(vendorId, clientId);

        log.debug("GET /mute/check: vendorId={}, clientId={}, muted={}, requestId={}",
                vendorId, MaskingUtil.maskClientId(clientId), muted, requestId);

        MuteStatusResponse response = MuteStatusResponse.builder()
                .vendorId(vendorId)
                .clientId(clientId)
                .muted(muted)
                .build();

        return ResponseEntity.ok(ApiResponse.success(response, requestId));
    }

    /**
     * POST /api/v1/mute/clear
     *
     * Appelé par la commande secrète "continue +237..." (FR-10).
     * Réactive le bot pour un client précédemment muté.
     *
     * Request: { vendorId, clientId }
     * Response 200: MuteStatusResponse avec muted=false, unmutedAt
     * Response 404: MUTE_STATE_NOT_FOUND (client jamais muté)
     */
    @PostMapping("/clear")
    public ResponseEntity<ApiResponse<MuteStatusResponse>> clearMute(
            @Valid @RequestBody MuteRequest request) {

        String requestId = MDC.get("requestId");
        log.info("POST /mute/clear: vendorId={}, clientId={}, requestId={}",
                request.getVendorId(), MaskingUtil.maskClientId(request.getClientId()), requestId);

        var state = muteStateService.clearMute(
                request.getVendorId(),
                request.getClientId(),
                "SECRET_COMMAND");

        MuteStatusResponse response = MuteStatusResponse.builder()
                .vendorId(state.getVendorId())
                .clientId(state.getClientId())
                .muted(false)
                .unmutedAt(state.getUnmutedAt())
                .message("Bot réactivé pour ce client.")
                .build();

        return ResponseEntity.ok(ApiResponse.success(response, requestId));
    }
}
