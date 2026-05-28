package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.AdminSessionRequest;
import com.lepetitdumarche.api.dto.AdminSessionResponse;
import com.lepetitdumarche.api.dto.AdminSessionStatusResponse;
import com.lepetitdumarche.service.AdminSessionService;
import com.lepetitdumarche.service.AdminSessionService.AdminCommandResult;
import com.lepetitdumarche.service.AdminSessionService.SessionStatusResult;
import com.lepetitdumarche.util.MaskingUtil;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * AdminSessionController — Endpoints REST pour la machine d'états admin WhatsApp.
 *
 * Appelé par n8n après filtrage des messages admin.
 * Tous les endpoints sont protégés par OTP JWT (Spring Security).
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/admin/session")
@RequiredArgsConstructor
public class AdminSessionController {

    private final AdminSessionService adminSessionService;

    /**
     * POST /api/v1/admin/session/process
     *
     * Traite une commande admin WhatsApp entrante.
     * Appelé par n8n quand un message du numéro admin est détecté.
     *
     * @param request contient vendorPhone, vendorId, messageText
     * @return AdminSessionResponse avec le message WhatsApp à envoyer
     */
    @PostMapping("/process")
    public ResponseEntity<AdminSessionResponse> processCommand(
            @Valid @RequestBody AdminSessionRequest request) {

        log.info("ADMIN_PROCESS: vendorId={}, phoneNumber={}",
                request.getVendorId(), MaskingUtil.maskClientId(request.getVendorPhone()));

        AdminCommandResult result = adminSessionService.processCommand(
                request.getVendorId(),
                request.getVendorPhone(),
                request.getMessageText()
        );

        AdminSessionResponse response = AdminSessionResponse.builder()
                .sessionId(result.sessionId())
                .currentState(result.currentState())
                .responseMessage(result.responseMessage())
                .sessionExpired(result.sessionExpired())
                .build();

        if (result.sessionExpired()) {
            return ResponseEntity.status(HttpStatus.GONE).body(response);
        }

        return ResponseEntity.ok(response);
    }

    /**
     * GET /api/v1/admin/session/{vendorId}
     *
     * Retourne l'état courant de la session admin pour un vendeur.
     * Utilisé pour le monitoring et le debug.
     *
     * @param vendorId identifiant du vendeur
     * @return AdminSessionStatusResponse
     */
    @GetMapping("/{vendorId}")
    public ResponseEntity<AdminSessionStatusResponse> getSessionStatus(
            @PathVariable String vendorId) {

        log.debug("ADMIN_STATUS: vendorId={}", vendorId);

        SessionStatusResult result = adminSessionService.getCurrentSession(vendorId);

        AdminSessionStatusResponse response = AdminSessionStatusResponse.builder()
                .sessionId(result.sessionId())
                .currentState(result.currentState())
                .expiresAt(result.expiresAt())
                .hasActiveSession(result.hasActiveSession())
                .build();

        return ResponseEntity.ok(response);
    }
}
