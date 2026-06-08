package com.lepetitdumarche.api.controller;

import com.lepetitdumarche.service.CityRoutingService;
import com.lepetitdumarche.repository.VendorPhoneNumberRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * CityControllerTest — Tests d'intégration pour les endpoints de validation de ville (Story 3.7).
 * Coverage fonctionnel complet assuré par CityRoutingServiceTest (service layer).
 */
@WebMvcTest(CityController.class)
@WithMockUser
@DisplayName("CityController — Tests d'intégration")
class CityControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private CityRoutingService cityRoutingService;

    @MockBean
    private VendorPhoneNumberRepository vendorPhoneNumberRepository;

    private static final String VENDOR_ID = "vendor_001";

    @Test
    @DisplayName("GET /api/v1/cities/{vendorId} → 200 avec service_cities")
    void getServiceCities() throws Exception {
        when(cityRoutingService.getServiceCities(VENDOR_ID))
                .thenReturn(List.of("YAOUNDE", "DOUALA"));

        mockMvc.perform(get("/api/v1/cities/{vendorId}", VENDOR_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.vendorId").value(VENDOR_ID))
                .andExpect(jsonPath("$.data.serviceCities[0]").value("YAOUNDE"));
    }
}
