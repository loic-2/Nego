package com.lepetitdumarche.service;

import com.lepetitdumarche.domain.Vendor;
import com.lepetitdumarche.exception.CityExtractionFailedException;
import com.lepetitdumarche.exception.CityNotInServiceAreaException;
import com.lepetitdumarche.exception.VendorNotFoundException;
import com.lepetitdumarche.repository.VendorRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * CityRoutingServiceTest — Tests unitaires pour l'extraction et validation de ville (Story 3.7).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("CityRoutingService — Tests Unitaires")
class CityRoutingServiceTest {

    @Mock
    private VendorRepository vendorRepository;

    @InjectMocks
    private CityRoutingService cityRoutingService;

    private static final String VENDOR_ID = "vendor_001";

    private Vendor vendor;

    @BeforeEach
    void setUp() {
        vendor = new Vendor();
        vendor.setId(VENDOR_ID);
        vendor.setBusinessName("Test Vendor");
        vendor.setPrimaryCity("Yaoundé");
        vendor.setServiceCities("[\"Yaoundé\", \"Douala\"]");
        vendor.setStatus("ACTIVE");
    }

    @Nested
    @DisplayName("extractAndValidateCity — Extraction de ville")
    class ExtractAndValidateCity {

        @BeforeEach
        void setUp() {
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(vendor));
        }

        @Test
        @DisplayName("Yaoundé — adresse claire → YAOUNDE")
        void yaoundeClearAddress() {
            String city = cityRoutingService.extractAndValidateCity(
                    "Yaoundé, Mendong, marché central", VENDOR_ID);
            assertThat(city).isEqualTo("YAOUNDE");
        }

        @Test
        @DisplayName("Douala — variation orthographique → DOUALA")
        void doualaVariantSpelling() {
            String city = cityRoutingService.extractAndValidateCity(
                    "douala, akwa, rue 123", VENDOR_ID);
            assertThat(city).isEqualTo("DOUALA");
        }

        @Test
        @DisplayName("Yaoundé — abréviation 'yde' → YAOUNDE")
        void yaoundeAbbreviationYde() {
            String city = cityRoutingService.extractAndValidateCity(
                    "yde, mokolo", VENDOR_ID);
            assertThat(city).isEqualTo("YAOUNDE");
        }

        @Test
        @DisplayName("Adresse sans ville → CityExtractionFailedException")
        void noCityInAddress() {
            assertThatThrownBy(() ->
                    cityRoutingService.extractAndValidateCity("marché central, stall 42", VENDOR_ID))
                    .isInstanceOf(CityExtractionFailedException.class);
        }

        @Test
        @DisplayName("Ville hors zone de service → CityNotInServiceAreaException")
        void cityNotInServiceArea() {
            Vendor restrictedVendor = new Vendor();
            restrictedVendor.setId("vendor_only_yaounde");
            restrictedVendor.setBusinessName("Restricted Vendor");
            restrictedVendor.setPrimaryCity("Yaoundé");
            restrictedVendor.setServiceCities("[\"Yaoundé\"]");
            restrictedVendor.setStatus("ACTIVE");
            when(vendorRepository.findById("vendor_only_yaounde"))
                    .thenReturn(Optional.of(restrictedVendor));

            assertThatThrownBy(() ->
                    cityRoutingService.extractAndValidateCity("Douala, Akwa", "vendor_only_yaounde"))
                    .isInstanceOf(CityNotInServiceAreaException.class);
        }

        @Test
        @DisplayName("Adresse vide → CityExtractionFailedException")
        void emptyAddress() {
            assertThatThrownBy(() ->
                    cityRoutingService.extractAndValidateCity("", VENDOR_ID))
                    .isInstanceOf(CityExtractionFailedException.class);
        }

        @Test
        @DisplayName("Adresse null → CityExtractionFailedException")
        void nullAddress() {
            assertThatThrownBy(() ->
                    cityRoutingService.extractAndValidateCity(null, VENDOR_ID))
                    .isInstanceOf(CityExtractionFailedException.class);
        }

        @Test
        @DisplayName("Adresse avec accents → normalisation OK")
        void accentedAddress() {
            String city = cityRoutingService.extractAndValidateCity(
                    "Yaoundé, Mfoundi", VENDOR_ID);
            assertThat(city).isEqualTo("YAOUNDE");
        }

        @Test
        @DisplayName("Deux villes dans l'adresse → première détectée (YAOUNDE)")
        void twoCitiesInAddress() {
            // YAOUNDE is checked first in keyword map; "yaounde" matches
            String city = cityRoutingService.extractAndValidateCity(
                    "Douala Akwa, près de Yaoundé", VENDOR_ID);
            assertThat(city).isEqualTo("YAOUNDE");
        }

        @Test
        @DisplayName("Nom ville en anglais → YAOUNDE")
        void englishCityName() {
            String city = cityRoutingService.extractAndValidateCity(
                    "Yaounde central market", VENDOR_ID);
            assertThat(city).isEqualTo("YAOUNDE");
        }

        @Test
        @DisplayName("Fautes de frappe non tolérées → extraction échoue")
        void typoNotTolerated() {
            assertThatThrownBy(() ->
                    cityRoutingService.extractAndValidateCity("yaound", VENDOR_ID))
                    .isInstanceOf(CityExtractionFailedException.class);
        }
    }

    @Nested
    @DisplayName("getServiceCities — Récupération des villes")
    class GetServiceCities {

        @BeforeEach
        void setUp() {
            when(vendorRepository.findById(VENDOR_ID)).thenReturn(Optional.of(vendor));
        }

        @Test
        @DisplayName("service_cities configuré → retourne primary_city + service_cities")
        void configuredServiceCities() {
            List<String> cities = cityRoutingService.getServiceCities(VENDOR_ID);
            assertThat(cities).contains("YAOUNDE", "DOUALA");
        }

        @Test
        @DisplayName("service_cities = null → fallback primary_city uniquement")
        void nullServiceCities() {
            vendor.setServiceCities(null);
            List<String> cities = cityRoutingService.getServiceCities(VENDOR_ID);
            assertThat(cities).containsExactly("YAOUNDE");
        }

        @Test
        @DisplayName("Vendor non trouvé → VendorNotFoundException")
        void vendorNotFound() {
            when(vendorRepository.findById("nonexistent")).thenReturn(Optional.empty());
            assertThatThrownBy(() ->
                    cityRoutingService.getServiceCities("nonexistent"))
                    .isInstanceOf(VendorNotFoundException.class);
        }

        @Test
        @DisplayName("primary_city implicite toujours incluse")
        void primaryCityAlwaysIncluded() {
            vendor.setServiceCities("[\"DOUALA\"]");
            List<String> cities = cityRoutingService.getServiceCities(VENDOR_ID);
            assertThat(cities).contains("YAOUNDE", "DOUALA");
        }
    }

    @Nested
    @DisplayName("normalize — Normalisation de chaînes")
    class Normalize {

        @Test
        @DisplayName("Normalise minuscules, sans accents")
        void normalizeAccents() {
            assertThat(CityRoutingService.normalize("Yaoundé")).isEqualTo("yaounde");
            assertThat(CityRoutingService.normalize("DOUALA")).isEqualTo("douala");
        }

        @Test
        @DisplayName("Normalise null → chaîne vide")
        void normalizeNull() {
            assertThat(CityRoutingService.normalize(null)).isEmpty();
        }
    }

    @Nested
    @DisplayName("parseJsonArray — Parsing JSON simple")
    class ParseJsonArray {

        @Test
        @DisplayName("Parse tableau JSON")
        void parseJsonArray() {
            List<String> result = CityRoutingService.parseJsonArray("[\"Yaoundé\", \"Douala\"]");
            assertThat(result).containsExactly("Yaoundé", "Douala");
        }

        @Test
        @DisplayName("Parse JSON vide → liste vide")
        void parseEmptyJson() {
            List<String> result = CityRoutingService.parseJsonArray("[]");
            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("Parse null → liste vide")
        void parseNull() {
            List<String> result = CityRoutingService.parseJsonArray(null);
            assertThat(result).isEmpty();
        }
    }
}
