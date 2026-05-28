package com.lepetitdumarche.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Response DTO for POST /api/v1/queue/lock — Story 2.6.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QueueLockResponse {

    private boolean acquired;
    private String lockId;
    private long ttlRemainingSeconds;
    private int queuePosition;
    private long retryAfterMs;
}
