package com.lepetitdumarche.api.dto;

import com.lepetitdumarche.api.dto.LlmGenerateRequest;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Response DTO for GET /api/v1/conversations/{conversationId}/history — Story 2.6.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConversationHistoryResponse {

    private Long conversationId;
    private String clientId;
    private String vendorId;
    private long totalMessages;
    private List<LlmGenerateRequest.MessageEntry> messageHistory;
}
