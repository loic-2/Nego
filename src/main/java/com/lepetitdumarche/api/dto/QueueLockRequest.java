package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Request DTO for POST /api/v1/queue/lock — Story 2.6.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QueueLockRequest {

    @NotBlank
    private String clientId;

    @NotBlank
    private String vendorId;

    private boolean waitForLock = true;

    @Max(60000)
    private long waitTimeoutMs = 10_000;
}
