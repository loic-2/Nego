package com.lepetitdumarche.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * MDC Request Filter — adds requestId to every log entry for cross-service correlation.
 * requestId is sourced from X-Request-Id header (set by n8n) or generated if absent.
 * Also propagates vendorId and clientId from request headers when present.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MdcRequestFilter extends OncePerRequestFilter {

    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final String VENDOR_ID_HEADER = "X-Vendor-Id";
    private static final String CLIENT_ID_HEADER = "X-Client-Id";

    private static final String MDC_REQUEST_ID = "requestId";
    private static final String MDC_VENDOR_ID = "vendorId";
    private static final String MDC_CLIENT_ID = "clientId";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            String requestId = request.getHeader(REQUEST_ID_HEADER);
            if (requestId == null || requestId.isBlank() || requestId.length() > 128) {
                // F-1: Reject oversized/missing header — generate safe UUID instead
                requestId = UUID.randomUUID().toString();
            }
            MDC.put(MDC_REQUEST_ID, requestId);

            String vendorId = request.getHeader(VENDOR_ID_HEADER);
            if (vendorId != null && !vendorId.isBlank()) {
                MDC.put(MDC_VENDOR_ID, vendorId);
            }

            String clientId = request.getHeader(CLIENT_ID_HEADER);
            if (clientId != null && !clientId.isBlank()) {
                MDC.put(MDC_CLIENT_ID, clientId);
            }

            // Propagate requestId in response for client tracing
            response.setHeader(REQUEST_ID_HEADER, requestId);

            filterChain.doFilter(request, response);
        } finally {
            // CRITICAL: Always clear MDC to prevent context leakage between threads
            MDC.remove(MDC_REQUEST_ID);
            MDC.remove(MDC_VENDOR_ID);
            MDC.remove(MDC_CLIENT_ID);
        }
    }
}
