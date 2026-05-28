package com.lepetitdumarche.api.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class OrderCreateRequest {
    private String clientId;
    private String vendorId;
    private String negotiationId;
    private Integer quantity;
    private java.math.BigDecimal agreedPrice;
    private String deliveryAddress;
    private String deliveryPreference;
}
