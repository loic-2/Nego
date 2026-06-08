package com.lepetitdumarche.exception;

import java.util.List;

/**
 * Exception levée quand la ville détectée dans l'adresse de livraison
 * n'est pas dans la zone de service du vendeur (service_cities).
 *
 * FR-15: Multi-city routing validation.
 */
public class CityNotInServiceAreaException extends RuntimeException {

    private final String detectedCity;
    private final List<String> serviceCities;

    public CityNotInServiceAreaException(String detectedCity, List<String> serviceCities) {
        super("City '" + detectedCity + "' not in service area: " + serviceCities);
        this.detectedCity = detectedCity;
        this.serviceCities = serviceCities;
    }

    public String getDetectedCity() {
        return detectedCity;
    }

    public List<String> getServiceCities() {
        return serviceCities;
    }
}
