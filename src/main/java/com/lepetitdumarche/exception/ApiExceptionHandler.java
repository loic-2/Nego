package com.lepetitdumarche.exception;

import com.lepetitdumarche.api.dto.ApiError;
import com.lepetitdumarche.api.dto.ApiResponse;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.context.request.WebRequest;

import java.util.UUID;

@ControllerAdvice
public class ApiExceptionHandler {

    private final MeterRegistry meterRegistry;
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    public ApiExceptionHandler(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    /**
     * Story 3.8: Helper to increment custom.errors.total counter for NFR-8 gate.
     * Each business exception handler calls this to track error rate.
     * Normalizes URIs to prevent cardinality explosion from path variables.
     */
    private void incrementErrorCounter(String exceptionName, WebRequest request) {
        if (meterRegistry != null) {
            String endpoint = normalizeEndpoint(request);
            meterRegistry.counter("custom.errors.total",
                    "type", "business",
                    "exception", exceptionName,
                    "endpoint", endpoint)
                    .increment();
        }
    }

    /**
     * Extracts and normalizes the request URI from WebRequest.
     * Strips path segments that look like IDs (numeric or UUID) to prevent
     * Prometheus cardinality explosion.
     */
    private String normalizeEndpoint(WebRequest request) {
        if (request == null) {
            return "unknown";
        }
        try {
            String desc = request.getDescription(false);
            if (desc == null || desc.isBlank()) {
                return "unknown";
            }
            // Extract URI part after "uri="
            String uri = "unknown";
            if (desc.contains("uri=")) {
                uri = desc.substring(desc.indexOf("uri=") + 4).split(";")[0].trim();
            }
            // Normalize: replace numeric segments and UUIDs with {id}
            uri = uri.replaceAll("/[0-9]+(?:/|$)", "/{id}$1");
            uri = uri.replaceAll(
                "/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}(?:/|$)",
                "/{id}$1");
            return uri;
        } catch (Exception e) {
            log.warn("Failed to normalize endpoint URI", e);
            return "unknown";
        }
    }

    // Story 1.4 — OTP exceptions
    @ExceptionHandler(OtpExpiredException.class)
    public ResponseEntity<ApiResponse<Void>> handleOtpExpiredException(
            OtpExpiredException ex, WebRequest request) {
        incrementErrorCounter("OtpExpiredException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("OTP_EXPIRED", "Code expiré, demandez un nouveau code", "Code expiré");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(OtpInvalidException.class)
    public ResponseEntity<ApiResponse<Void>> handleOtpInvalidException(
            OtpInvalidException ex, WebRequest request) {
        incrementErrorCounter("OtpInvalidException", request);
        String reqId = resolveRequestId(request);
        String message = "Code incorrect. " + ex.getRemainingAttempts() + " tentative(s) restante(s)";
        ApiError error = new ApiError("OTP_INVALID", message, "Code incorrect");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(OtpLockedException.class)
    public ResponseEntity<ApiResponse<Void>> handleOtpLockedException(
            OtpLockedException ex, WebRequest request) {
        incrementErrorCounter("OtpLockedException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("OTP_LOCKED", "Trop de tentatives, demandez un nouveau code", "Trop de tentatives");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(OtpRateLimitExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleOtpRateLimitExceededException(
            OtpRateLimitExceededException ex, WebRequest request) {
        incrementErrorCounter("OtpRateLimitExceededException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("OTP_RATE_LIMITED", "Trop de demandes OTP. Réessayez dans 10 minutes.", "Trop de demandes");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.TOO_MANY_REQUESTS);
    }

    @ExceptionHandler(WebhookSignatureException.class)
    public ResponseEntity<ApiResponse<Void>> handleWebhookSignatureException(
            WebhookSignatureException ex, WebRequest request) {
        incrementErrorCounter("WebhookSignatureException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError(ex.getCode(), ex.getMessage(), "Signature webhook invalide");
        HttpStatus status = "WEBHOOK_MISSING_SIGNATURE".equals(ex.getCode())
                ? HttpStatus.BAD_REQUEST : HttpStatus.UNAUTHORIZED;
        return new ResponseEntity<>(ApiResponse.error(error, reqId), status);
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnauthorizedException(
            UnauthorizedException ex, WebRequest request) {
        incrementErrorCounter("UnauthorizedException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("UNAUTHORIZED", ex.getMessage(), "Non autorisé");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.UNAUTHORIZED);
    }


    // F-5: gestionnaire global @Valid — retourne HTTP 400 avec les violations de contrainte
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(
            MethodArgumentNotValidException ex, WebRequest request) {
        incrementErrorCounter("MethodArgumentNotValidException", request);
        String reqId = resolveRequestId(request);
        String detail = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .reduce((a, b) -> a + "; " + b).orElse("Validation failed");
        ApiError error = new ApiError("VALIDATION_ERROR", detail, "Informations invalides");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.BAD_REQUEST);
    }

    // F-2: gestionnaire global VendorNotFoundException (défense en profondeur)
    @ExceptionHandler(VendorNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleVendorNotFoundException(
            VendorNotFoundException ex, WebRequest request) {
        incrementErrorCounter("VendorNotFoundException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("VENDOR_NOT_FOUND", ex.getMessage(), "Vendeur introuvable");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.NOT_FOUND);
    }

    // Story 2.3 — NLP Intent Extraction (FR-3)
    @ExceptionHandler(ConversationNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleConversationNotFoundException(
            ConversationNotFoundException ex, WebRequest request) {
        incrementErrorCounter("ConversationNotFoundException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("CONVERSATION_NOT_FOUND", ex.getMessage(), "Conversation introuvable");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler(CircuitBreakerException.class)
    public ResponseEntity<ApiResponse<Void>> handleCircuitBreakerException(CircuitBreakerException ex, WebRequest request) {
        incrementErrorCounter("CircuitBreakerException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("PRICING_CIRCUIT_BREAKER", ex.getMessage(), "Désolé, ce prix n'est pas possible");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(PriceHallucinationException.class)
    public ResponseEntity<ApiResponse<Void>> handlePriceHallucinationException(PriceHallucinationException ex, WebRequest request) {
        incrementErrorCounter("PriceHallucinationException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("HALLUCINATION_DETECTED", ex.getMessage(), "Réessayez dans un moment");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgumentException(IllegalArgumentException ex, WebRequest request) {
        incrementErrorCounter("IllegalArgumentException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("BAD_REQUEST", ex.getMessage(), "Désolé, information invalide");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.BAD_REQUEST);
    }

    // Story 2.2 — Webhook Processing (FR-1, FR-2)
    @ExceptionHandler(WebhookProcessingException.class)
    public ResponseEntity<ApiResponse<Void>> handleWebhookProcessingException(
            WebhookProcessingException ex, WebRequest request) {
        incrementErrorCounter("WebhookProcessingException", request);
        String reqId = resolveRequestId(request);
        log.error("WEBHOOK_PROCESSING_ERROR: service={}", ex.getService(), ex);
        ApiError error = new ApiError("WEBHOOK_PROCESSING_ERROR",
                "Service '" + ex.getService() + "' indisponible. Réessayez.", null);
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.SERVICE_UNAVAILABLE);
    }

    // Story 2.1 — Mute State (FR-8)
    @ExceptionHandler(MuteStateNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleMuteStateNotFoundException(
            MuteStateNotFoundException ex, WebRequest request) {
        incrementErrorCounter("MuteStateNotFoundException", request);
        String reqId = resolveRequestId(request);
        log.warn("MUTE_STATE_NOT_FOUND: vendorId={}, clientId={}",
                ex.getVendorId(), ex.getClientId());
        ApiError error = new ApiError("MUTE_STATE_NOT_FOUND", ex.getMessage(),
                "Aucun état de mute trouvé pour ce client");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.NOT_FOUND);
    }

    // Story 3.7 — Multi-City Routing (FR-15)
    @ExceptionHandler(CityNotInServiceAreaException.class)
    public ResponseEntity<ApiResponse<Void>> handleCityNotInServiceAreaException(
            CityNotInServiceAreaException ex, WebRequest request) {
        incrementErrorCounter("CityNotInServiceAreaException", request);
        String reqId = resolveRequestId(request);
        String citiesList = String.join(", ", ex.getServiceCities());
        String clientMessage = "Désolé, nous ne livrons pas encore à " + ex.getDetectedCity()
                + ". Villes disponibles: " + citiesList + ".";
        ApiError error = new ApiError("CITY_NOT_IN_SERVICE_AREA",
                "La ville '" + ex.getDetectedCity() + "' n'est pas dans la zone de service.",
                clientMessage);
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(CityExtractionFailedException.class)
    public ResponseEntity<ApiResponse<Void>> handleCityExtractionFailedException(
            CityExtractionFailedException ex, WebRequest request) {
        incrementErrorCounter("CityExtractionFailedException", request);
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("CITY_EXTRACTION_FAILED",
                "Impossible de détecter une ville dans l'adresse fournie.",
                "Pouvez-vous préciser votre ville de livraison ? Ex: Yaoundé, Douala...");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGlobalException(Exception ex, WebRequest request) {
        incrementErrorCounter(ex.getClass().getSimpleName(), request);
        String reqId = resolveRequestId(request);
        log.error("GLOBAL_ERROR_HANDLER: type={}", ex.getClass().getSimpleName(), ex);
        // Ne pas exposer ex.getMessage() au client — risque info disclosure (stack trace, noms de tables)
        ApiError error = new ApiError("INTERNAL_ERROR", "Une erreur interne s'est produite", "Réessayez dans un moment");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private String resolveRequestId(WebRequest request) {
        String header = request.getHeader("X-Request-ID");
        return (header != null && !header.isBlank()) ? header : UUID.randomUUID().toString();
    }
}
