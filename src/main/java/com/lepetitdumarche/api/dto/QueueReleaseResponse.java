package com.lepetitdumarche.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Response DTO for POST /api/v1/queue/release — Story 2.6.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QueueReleaseResponse {

    private boolean released;
    private String lockId;
    private String reason;
    private long currentLockTtlSeconds;
}
