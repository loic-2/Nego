package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.api.dto.ApiError;
import com.lepetitdumarche.api.dto.ApiResponse;
import com.lepetitdumarche.exception.CityExtractionFailedException;
import com.lepetitdumarche.exception.CityNotInServiceAreaException;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.service.CityRoutingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * OrderController — Order creation and lifecycle management.
 * Full implementation in Story 4.1: Order Capture + CaD lifecycle.
 *
 * Story 3.7 (FR-15): City validation integrated. The endpoint validates
 * the delivery city against the vendor's service_cities before creating an order.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final CityRoutingService cityRoutingService;

    // TODO: Story 4.1 — Full order lifecycle implementation
    // Inject: OrderRepository, NegotiationRepository, AuditLogRepository

    /**
     * POST /api/v1/orders
     *
     * Creates an order with city validation (FR-15, Story 3.7).
     * Full implementation in Story 4.1.
     *
     * Request body: { vendorId, deliveryAddress, ... }
     */
    @PostMapping
    public ResponseEntity<ApiResponse<Map<String, String>>> createOrder(
            @RequestBody Map<String, Object> request) {

        String requestId = MDC.get("requestId");
        String vendorId = (String) request.getOrDefault("vendorId", "unknown");

        // FR-15: City validation
        String deliveryAddress = (String) request.get("deliveryAddress");
        if (deliveryAddress != null && !deliveryAddress.isBlank()) {
            try {
                String deliveryCity = cityRoutingService.extractAndValidateCity(
                        deliveryAddress, vendorId);
                log.info("ORDER_CITY_VALIDATED: vendorId={}, deliveryCity={}, requestId={}",
                        vendorId, deliveryCity, requestId);
            } catch (CityNotInServiceAreaException ex) {
                String citiesList = String.join(", ", ex.getServiceCities());
                String clientMsg = "Désolé, nous ne livrons pas encore à " + ex.getDetectedCity()
                        + ". Villes disponibles: " + citiesList + ".";
                ApiError error = new ApiError("CITY_NOT_IN_SERVICE_AREA",
                        "City not in service area", clientMsg);
                return ResponseEntity.badRequest().body(ApiResponse.error(error, requestId));
            } catch (CityExtractionFailedException ex) {
                ApiError error = new ApiError("CITY_EXTRACTION_FAILED",
                        "Cannot extract city from address",
                        "Pouvez-vous préciser votre ville de livraison ? Ex: Yaoundé, Douala...");
                return ResponseEntity.badRequest().body(ApiResponse.error(error, requestId));
            } catch (VendorNotFoundException ex) {
                ApiError error = new ApiError("VENDOR_NOT_FOUND",
                        "Vendor not found", "Vendeur introuvable");
                return ResponseEntity.status(404).body(ApiResponse.error(error, requestId));
            }
        }

        // TODO: Story 4.1 — Full order creation implementation
        return ResponseEntity.status(501)
                .body(ApiResponse.success(
                        Map.of("status", "NOT_IMPLEMENTED",
                               "message", "Story 4.1 — Pending implementation"),
                        requestId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, String>> getOrder(@PathVariable Long id) {
        return ResponseEntity.status(501)
                .body(Map.of("status", "NOT_IMPLEMENTED", "message", "Story 4.1 — Pending implementation"));
    }
}
