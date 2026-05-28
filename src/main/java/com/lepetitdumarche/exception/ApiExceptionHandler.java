package com.lepetitdumarche.exception;

import com.lepetitdumarche.api.dto.ApiError;
import com.lepetitdumarche.api.dto.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.context.request.WebRequest;

import java.util.UUID;

@ControllerAdvice
public class ApiExceptionHandler {

    // Story 1.4 — OTP exceptions
    @ExceptionHandler(OtpExpiredException.class)
    public ResponseEntity<ApiResponse<Void>> handleOtpExpiredException(
            OtpExpiredException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("OTP_EXPIRED", "Code expiré, demandez un nouveau code", "Code expiré");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(OtpInvalidException.class)
    public ResponseEntity<ApiResponse<Void>> handleOtpInvalidException(
            OtpInvalidException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        String message = "Code incorrect. " + ex.getRemainingAttempts() + " tentative(s) restante(s)";
        ApiError error = new ApiError("OTP_INVALID", message, "Code incorrect");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(OtpLockedException.class)
    public ResponseEntity<ApiResponse<Void>> handleOtpLockedException(
            OtpLockedException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("OTP_LOCKED", "Trop de tentatives, demandez un nouveau code", "Trop de tentatives");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(OtpRateLimitExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleOtpRateLimitExceededException(
            OtpRateLimitExceededException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("OTP_RATE_LIMITED", "Trop de demandes OTP. Réessayez dans 10 minutes.", "Trop de demandes");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.TOO_MANY_REQUESTS);
    }

    @ExceptionHandler(WebhookSignatureException.class)
    public ResponseEntity<ApiResponse<Void>> handleWebhookSignatureException(
            WebhookSignatureException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError(ex.getCode(), ex.getMessage(), "Signature webhook invalide");
        HttpStatus status = "WEBHOOK_MISSING_SIGNATURE".equals(ex.getCode())
                ? HttpStatus.BAD_REQUEST : HttpStatus.UNAUTHORIZED;
        return new ResponseEntity<>(ApiResponse.error(error, reqId), status);
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnauthorizedException(
            UnauthorizedException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("UNAUTHORIZED", ex.getMessage(), "Non autorisé");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.UNAUTHORIZED);
    }


    // F-5: gestionnaire global @Valid — retourne HTTP 400 avec les violations de contrainte
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(
            MethodArgumentNotValidException ex, WebRequest request) {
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
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("VENDOR_NOT_FOUND", ex.getMessage(), "Vendeur introuvable");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.NOT_FOUND);
    }

    // Story 2.3 — NLP Intent Extraction (FR-3)
    @ExceptionHandler(ConversationNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleConversationNotFoundException(
            ConversationNotFoundException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("CONVERSATION_NOT_FOUND", ex.getMessage(), "Conversation introuvable");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler(CircuitBreakerException.class)
    public ResponseEntity<ApiResponse<Void>> handleCircuitBreakerException(CircuitBreakerException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("PRICING_CIRCUIT_BREAKER", ex.getMessage(), "Désolé, ce prix n'est pas possible");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.BAD_REQUEST);
    }

    @ExceptionHandler(PriceHallucinationException.class)
    public ResponseEntity<ApiResponse<Void>> handlePriceHallucinationException(PriceHallucinationException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("HALLUCINATION_DETECTED", ex.getMessage(), "Réessayez dans un moment");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgumentException(IllegalArgumentException ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        ApiError error = new ApiError("BAD_REQUEST", ex.getMessage(), "Désolé, information invalide");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.BAD_REQUEST);
    }

    // Story 2.2 — Webhook Processing (FR-1, FR-2)
    @ExceptionHandler(WebhookProcessingException.class)
    public ResponseEntity<ApiResponse<Void>> handleWebhookProcessingException(
            WebhookProcessingException ex, WebRequest request) {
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
        String reqId = resolveRequestId(request);
        log.warn("MUTE_STATE_NOT_FOUND: vendorId={}, clientId={}",
                ex.getVendorId(), ex.getClientId());
        ApiError error = new ApiError("MUTE_STATE_NOT_FOUND", ex.getMessage(),
                "Aucun état de mute trouvé pour ce client");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGlobalException(Exception ex, WebRequest request) {
        String reqId = resolveRequestId(request);
        // Ne pas exposer ex.getMessage() au client — risque info disclosure (stack trace, noms de tables)
        ApiError error = new ApiError("INTERNAL_ERROR", "Une erreur interne s'est produite", "Réessayez dans un moment");
        return new ResponseEntity<>(ApiResponse.error(error, reqId), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ApiExceptionHandler.class);

    private String resolveRequestId(WebRequest request) {
        String header = request.getHeader("X-Request-ID");
        return (header != null && !header.isBlank()) ? header : UUID.randomUUID().toString();
    }
}
