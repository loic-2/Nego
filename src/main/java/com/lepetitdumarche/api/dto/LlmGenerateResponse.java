package com.lepetitdumarche.api.dto;

import lombok.Builder;

import java.util.List;

/**
 * Response DTO for POST /api/v1/llm/generate — Story 2.5.
 */
@Builder
public record LlmGenerateResponse(
        Long conversationId,
        String responseText,
        int warmthLevel,
        double confidence,
        String llmUsed,
        List<String> tacticsUsed,
        long generationLatencyMs,
        boolean fallbackTriggered,
        String fallbackReason
) {}
