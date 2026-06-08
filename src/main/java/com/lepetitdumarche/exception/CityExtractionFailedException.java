package com.lepetitdumarche.exception;

/**
 * Exception levée quand aucune ville camerounaise n'a pu être extraite
 * depuis l'adresse de livraison fournie.
 *
 * FR-15: Multi-city routing — city extraction.
 */
public class CityExtractionFailedException extends RuntimeException {

    public CityExtractionFailedException(String address) {
        super("Failed to extract city from address");
    }

    public CityExtractionFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
