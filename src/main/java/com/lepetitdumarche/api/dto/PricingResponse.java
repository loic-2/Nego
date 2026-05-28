package com.lepetitdumarche.api.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.math.BigDecimal;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PricingResponse {
    private String negotiationId;
    private String articleDetected;
    private Integer quantityRequested;
    private BigDecimal suggestedPrice;
    private BigDecimal maxDiscount;
    private BigDecimal minAllowedPrice;
    private String llmResponse;
    private Integer warmthLevel;
    private Double confidenceScore;
    private Integer variableDelaySeconds;
    private String estimatedTotalDelay;
}
