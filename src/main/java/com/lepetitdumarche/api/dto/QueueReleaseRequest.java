package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Request DTO for POST /api/v1/queue/release — Story 2.6.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QueueReleaseRequest {

    @NotBlank
    private String clientId;

    @NotBlank
    private String vendorId;

    @NotBlank
    private String lockId;
}
