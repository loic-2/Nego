package com.lepetitdumarche.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * DTO pour la réponse de validation de ville (POST /api/v1/cities/validate).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CityValidationResponse {

    private String vendorId;
    private String deliveryCity;
    private boolean valid;
}
