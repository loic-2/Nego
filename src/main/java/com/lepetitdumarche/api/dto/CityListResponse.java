package com.lepetitdumarche.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * DTO pour la liste des villes desservies (GET /api/v1/cities/{vendorId}).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CityListResponse {

    private String vendorId;
    private String primaryCity;
    private List<String> serviceCities;
}
