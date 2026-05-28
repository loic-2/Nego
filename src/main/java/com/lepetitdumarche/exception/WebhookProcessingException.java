package com.lepetitdumarche.exception;

/**
 * WebhookProcessingException — levée quand le traitement d'un webhook
 * échoue pour cause d'indisponibilité d'un service sous-jacent (DB, Redis...).
 *
 * HTTP 503 — le contrôleur doit mapper cette exception vers une réponse
 * permettant à n8n de retry avec backoff.
 */
public class WebhookProcessingException extends RuntimeException {

    private final String service;

    public WebhookProcessingException(String service, String message) {
        super("Service '" + service + "' indisponible : " + message);
        this.service = service;
    }

    public WebhookProcessingException(String service, String message, Throwable cause) {
        super("Service '" + service + "' indisponible : " + message, cause);
        this.service = service;
    }

    public String getService() {
        return service;
    }
}
