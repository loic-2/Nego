package com.lepetitdumarche.config.security;

import com.lepetitdumarche.service.AuthService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.Set;

/**
 * OtpAuthenticationFilter — JWT authentication filter (Story 1.4 AC-3).
 *
 * Intercepts all requests except whitelisted endpoints.
 * Validates Bearer JWT token and sets SecurityContext with vendorId as principal.
 * NFR-12 : OTP-based authentication for all endpoints.
 */
@Slf4j
public class OtpAuthenticationFilter extends OncePerRequestFilter {

    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    // Whitelist paths — must match SecurityConfig.requestMatchers
    private static final Set<String> WHITELISTED_PATHS = Set.of(
        "/actuator/health",
        "/actuator/info",
        "/api/v1/auth/request-otp",
        "/api/v1/auth/verify-otp"
    );

    private final AuthService authService;

    public OtpAuthenticationFilter(AuthService authService) {
        this.authService = authService;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return WHITELISTED_PATHS.contains(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String authHeader = request.getHeader(AUTHORIZATION_HEADER);

        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            log.warn("Missing or invalid Authorization header: requestId={}, path={}",
                    MDC.get("requestId"), request.getRequestURI());
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Token invalide ou expiré");
            return;
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();

        try {
            Jws<Claims> claims = Jwts.parser()
                    .verifyWith(authService.getJwtSecretKey())
                    .build()
                    .parseSignedClaims(token);

            String vendorId = claims.getPayload().get("vendorId", String.class);

            if (vendorId == null || vendorId.isBlank()) {
                log.warn("JWT missing vendorId claim: requestId={}", MDC.get("requestId"));
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Token invalide ou expiré");
                return;
            }

            // Set authentication in security context
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(
                            vendorId, null, Collections.emptyList());
            SecurityContextHolder.getContext().setAuthentication(authentication);

            // Propagate vendorId to MDC for logging
            MDC.put("vendorId", vendorId);

            filterChain.doFilter(request, response);

        } catch (JwtException e) {
            log.warn("JWT validation failed: type={}, requestId={}",
                    e.getClass().getSimpleName(), MDC.get("requestId"));
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Token invalide ou expiré");
        } finally {
            SecurityContextHolder.clearContext();
            MDC.remove("vendorId");
        }
    }
}
