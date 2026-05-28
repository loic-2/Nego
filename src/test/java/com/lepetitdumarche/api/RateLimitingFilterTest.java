package com.lepetitdumarche.api;

import com.lepetitdumarche.config.security.RateLimitingFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * RateLimitingFilterTest — AC-8 (Story 1.4).
 *
 * Teste le filtre Bucket4j : 100 requêtes/minute par vendeur.
 * Vérifie que la 101e requête retourne HTTP 429.
 */
@ExtendWith(MockitoExtension.class)
class RateLimitingFilterTest {

    @Mock
    private HttpServletRequest request;

    @Mock
    private HttpServletResponse response;

    @Mock
    private FilterChain filterChain;

    @Mock
    private SecurityContext securityContext;

    @Mock
    private Authentication authentication;

    private RateLimitingFilter filter;

    @BeforeEach
    void setUp() throws Exception {
        filter = new RateLimitingFilter();
        lenient().when(response.getWriter()).thenReturn(mock(java.io.PrintWriter.class));
        SecurityContextHolder.setContext(securityContext);
    }

    @Test
    void firstRequest_allowsThrough() throws Exception {
        // Arrange
        setupAuth("vendor-001");

        // Act
        filter.doFilter(request, response, filterChain);

        // Assert
        verify(filterChain).doFilter(request, response);
        verify(response, never()).setStatus(429);
    }

    @Test
    void hundredRequests_allAllowed() throws Exception {
        // Arrange
        setupAuth("vendor-001");

        // Act — 100 requêtes
        for (int i = 0; i < 100; i++) {
            filter.doFilter(request, response, filterChain);
        }

        // Assert — toutes passées
        verify(filterChain, times(100)).doFilter(request, response);
        verify(response, never()).setStatus(429);
    }

    @Test
    void oneHundredAndFirstRequest_returns429() throws Exception {
        // Arrange
        setupAuth("vendor-001");

        // Act — 101 requêtes (100 OK + 1 rate limited)
        for (int i = 0; i < 100; i++) {
            filter.doFilter(request, response, filterChain);
        }

        // La 101e doit être rejetée
        filter.doFilter(request, response, filterChain);

        // Assert
        verify(filterChain, times(100)).doFilter(request, response);
        verify(response).setStatus(429);
    }

    @Test
    void differentVendors_haveSeparateBuckets() throws Exception {
        // Arrange — vendor-001 makes 100 requests
        setupAuth("vendor-001");
        for (int i = 0; i < 100; i++) {
            filter.doFilter(request, response, filterChain);
        }

        // Reset mock to track only vendor-002 calls
        clearInvocations(filterChain, response);

        // Act — vendor-002 starts fresh
        setupAuth("vendor-002");
        filter.doFilter(request, response, filterChain);

        // Assert — vendor-002's first request is allowed (separate bucket)
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void unauthenticatedRequest_bypassesRateLimiting() throws Exception {
        // Arrange
        Authentication unauth = mock(Authentication.class);
        when(unauth.isAuthenticated()).thenReturn(false);
        when(securityContext.getAuthentication()).thenReturn(unauth);

        // Act
        filter.doFilter(request, response, filterChain);

        // Assert — bypass filter chain
        verify(filterChain).doFilter(request, response);
        verify(response, never()).setStatus(anyInt());
    }

    @Test
    void nullAuthentication_bypassesRateLimiting() throws Exception {
        // Arrange
        when(securityContext.getAuthentication()).thenReturn(null);

        // Act
        filter.doFilter(request, response, filterChain);

        // Assert
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void rateLimitedResponse_containsJsonError() throws Exception {
        // Arrange
        setupAuth("vendor-001");

        // Act — consume all 100 tokens
        for (int i = 0; i < 100; i++) {
            filter.doFilter(request, response, filterChain);
        }
        // 101e = rate limited
        filter.doFilter(request, response, filterChain);

        // Assert
        verify(response).setContentType("application/json");
        verify(response.getWriter()).write(contains("TOO_MANY_REQUESTS"));
    }

    // Helper: set up authenticated security context for a vendor
    private void setupAuth(String vendorId) {
        Authentication auth = mock(Authentication.class);
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getName()).thenReturn(vendorId);
        when(auth.getPrincipal()).thenReturn(vendorId);
        when(securityContext.getAuthentication()).thenReturn(auth);
    }
}
