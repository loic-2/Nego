package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.*;
import com.lepetitdumarche.service.SequentialQueueService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * SequentialQueueController — Endpoints de lock/release séquentiels (H12, Story 2.6).
 *
 * POST /api/v1/queue/lock    — Acquérir un verrou distribué Redis pour (vendorId, clientId)
 * POST /api/v1/queue/release — Libérer le verrou
 *
 * Protégé par OTP via OtpAuthenticationFilter + Rate Limiting.
 * Appelé par n8n pour garantir un seul workflow actif par client.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/queue")
@RequiredArgsConstructor
public class SequentialQueueController {

    private final SequentialQueueService queueService;

    /**
     * Tente d'acquérir un verrou séquentiel pour (vendorId, clientId).
     * Si waitForLock=true, polling jusqu'à waitTimeoutMs.
     */
    @PostMapping("/lock")
    public ResponseEntity<ApiResponse<QueueLockResponse>> lock(
            @Valid @RequestBody QueueLockRequest request,
            HttpServletRequest httpRequest) {

        String requestId = (String) httpRequest.getAttribute("requestId");
        log.info("QUEUE_LOCK_REQUEST: vendorId={}, clientId={}, waitForLock={}",
                request.getVendorId(), request.getClientId(), request.isWaitForLock());

        SequentialQueueService.LockResult result;

        if (request.isWaitForLock()) {
            result = queueService.lockWithWait(request.getVendorId(), request.getClientId());
        } else {
            result = queueService.tryLock(request.getVendorId(), request.getClientId());
        }

        QueueLockResponse response = QueueLockResponse.builder()
                .acquired(result.acquired())
                .lockId(result.lockId())
                .ttlRemainingSeconds(result.ttlRemainingSeconds())
                .queuePosition(result.acquired() ? 1 : 2)
                .retryAfterMs(result.acquired() ? 0 : 5_000)
                .build();

        return ResponseEntity.ok(ApiResponse.success(response, requestId));
    }

    /**
     * Libère le verrou séquentiel.
     * Utilise un script Lua atomique — ne libère que si le lockId correspond.
     */
    @PostMapping("/release")
    public ResponseEntity<ApiResponse<QueueReleaseResponse>> release(
            @Valid @RequestBody QueueReleaseRequest request,
            HttpServletRequest httpRequest) {

        String requestId = (String) httpRequest.getAttribute("requestId");
        log.info("QUEUE_RELEASE_REQUEST: vendorId={}, clientId={}",
                request.getVendorId(), request.getClientId());

        boolean released = queueService.release(
                request.getVendorId(), request.getClientId(), request.getLockId());

        QueueReleaseResponse response = QueueReleaseResponse.builder()
                .released(released)
                .lockId(request.getLockId())
                .reason(released ? null : "LOCK_STOLEN — lock already held by another workflow instance")
                .currentLockTtlSeconds(released ? 0 : queueService.getLockTtl(request.getVendorId(), request.getClientId()))
                .build();

        return ResponseEntity.ok(ApiResponse.success(response, requestId));
    }
}
