package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.*;
import com.lepetitdumarche.repository.VendorPhoneNumberRepository;
import com.lepetitdumarche.service.CityRoutingService;
import com.lepetitdumarche.util.MaskingUtil;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * CityController — Endpoints de validation de ville et lookup vendor par téléphone.
 *
 * GET  /api/v1/cities/{vendorId}     — lister les villes desservies
 * POST /api/v1/cities/validate       — valider une adresse de livraison
 * GET  /api/v1/admin/vendor-by-phone — lookup vendor par numéro WhatsApp
 *
 * FR-15: Multi-city routing.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class CityController {

    private final CityRoutingService cityRoutingService;
    private final VendorPhoneNumberRepository vendorPhoneNumberRepository;

    /**
     * GET /api/v1/cities/{vendorId}
     * Retourne la liste des villes desservies par le vendeur.
     */
    @GetMapping("/api/v1/cities/{vendorId}")
    public ResponseEntity<ApiResponse<CityListResponse>> getServiceCities(
            @PathVariable String vendorId) {
        String requestId = MDC.get("requestId");
        List<String> cities = cityRoutingService.getServiceCities(vendorId);
        String primaryCity = cities.isEmpty() ? null : cities.get(0);

        CityListResponse response = CityListResponse.builder()
                .vendorId(vendorId)
                .primaryCity(primaryCity)
                .serviceCities(cities)
                .build();

        return ResponseEntity.ok(ApiResponse.success(response, requestId));
    }

    /**
     * POST /api/v1/cities/validate
     * Valide une adresse de livraison et retourne le code ville.
     */
    @PostMapping("/api/v1/cities/validate")
    public ResponseEntity<ApiResponse<CityValidationResponse>> validateCity(
            @Valid @RequestBody CityValidationRequest request) {
        String requestId = MDC.get("requestId");

        log.info("CITY_VALIDATE_REQUEST: vendorId={}, requestId={}",
                request.getVendorId(), requestId);

        String deliveryCity = cityRoutingService.extractAndValidateCity(
                request.getDeliveryAddress(), request.getVendorId());

        CityValidationResponse response = CityValidationResponse.builder()
                .vendorId(request.getVendorId())
                .deliveryCity(deliveryCity)
                .valid(true)
                .build();

        return ResponseEntity.ok(ApiResponse.success(response, requestId));
    }

    /**
     * GET /api/v1/admin/vendor-by-phone?phone={}
     * Lookup vendor par numéro WhatsApp (utilisé par n8n pour le routage multi-phone).
     */
    @GetMapping("/api/v1/admin/vendor-by-phone")
    public ResponseEntity<ApiResponse<Map<String, Object>>> lookupVendorByPhone(
            @RequestParam @org.springframework.validation.annotation.Validated
            @jakarta.validation.constraints.Pattern(regexp = "^\\+237[0-9]{9}$",
                    message = "Format E.164 Cameroun requis: +237XXXXXXXXX")
            String phone) {

        log.debug("VENDOR_LOOKUP_BY_PHONE: phone={}", MaskingUtil.maskClientId(phone));
        String requestId = MDC.get("requestId");

        Map<String, Object> result = vendorPhoneNumberRepository.findByPhoneNumberAndStatus(phone, "ACTIVE")
                .map(vpn -> {
                    Map<String, Object> m = new java.util.HashMap<>();
                    m.put("found", true);
                    m.put("vendorId", vpn.getVendor().getId());
                    m.put("phoneLabel", vpn.getLabel());
                    m.put("isPrimary", vpn.getIsPrimary());
                    return m;
                })
                .orElse(Map.of("found", false, "vendorId", null));

        return ResponseEntity.ok(ApiResponse.success(result, requestId));
    }
}
