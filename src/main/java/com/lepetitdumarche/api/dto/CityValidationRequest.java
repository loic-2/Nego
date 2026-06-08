package com.lepetitdumarche.api.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO pour la validation d'une adresse de livraison (POST /api/v1/cities/validate).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CityValidationRequest {

    @NotBlank(message = "vendorId est requis")
    private String vendorId;

    @NotBlank(message = "deliveryAddress est requis")
    private String deliveryAddress;
}
