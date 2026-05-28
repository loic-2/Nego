package com.lepetitdumarche.config.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * RateLimitingFilter — Token-bucket rate limiting per vendor (Story 1.4 AC-4).
 *
 * 100 requests/minute per vendor.
 * Uses Bucket4j in-memory buckets (per-instance rate limiting for MVP).
 * Chaos H hardening: si Redis KO, mode pass-through avec log WARN.
 */
@Slf4j
public class RateLimitingFilter extends OncePerRequestFilter {

    private static final int MAX_REQUESTS_PER_MINUTE = 100;
    private final Map<String, Bucket> vendorBuckets = new ConcurrentHashMap<>();

    public RateLimitingFilter() {
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        if (auth == null || !auth.isAuthenticated() || auth.getPrincipal() == null) {
            filterChain.doFilter(request, response);
            return;
        }

        // Use auth.getName() which is always a String (avoid ClassCastException with UserDetails etc.)
        String vendorId = auth.getName();

        try {
            Bucket bucket = vendorBuckets.computeIfAbsent(vendorId, this::createBucket);

            if (bucket.tryConsume(1)) {
                filterChain.doFilter(request, response);
            } else {
                log.warn("Rate limit exceeded: vendorId={}, requestId={}",
                        vendorId, MDC.get("requestId"));
                response.setStatus(429); // HTTP 429 Too Many Requests
                response.setContentType("application/json");
                if (!response.isCommitted()) {
                    response.getWriter().write(
                        "{\"success\":false,\"error\":{\"code\":\"TOO_MANY_REQUESTS\"," +
                        "\"message\":\"Trop de requêtes, réessayez dans un moment\"}}");
                }
            }
        } catch (RedisConnectionFailureException e) {
            // Chaos H: Redis KO → mode pass-through
            log.warn("Rate limiter Redis KO, pass-through mode: vendorId={}", vendorId);
            filterChain.doFilter(request, response);
        }
    }

    private Bucket createBucket(String vendorId) {
        return Bucket.builder()
                .addLimit(Bandwidth.classic(MAX_REQUESTS_PER_MINUTE,
                        Refill.intervally(MAX_REQUESTS_PER_MINUTE, Duration.ofMinutes(1))))
                .build();
    }
}
