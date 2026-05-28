package com.lepetitdumarche.api;

import com.lepetitdumarche.exception.OtpRateLimitExceededException;
import com.lepetitdumarche.repository.VendorRepository;
import com.lepetitdumarche.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * OtpRateLimitTest — AC-8 (Story 1.4).
 *
 * Teste la limite de 3 requêtes OTP par fenêtre de 10 minutes.
 * Vérifie le lockout après dépassement.
 */
@ExtendWith(MockitoExtension.class)
class OtpRateLimitTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private VendorRepository vendorRepository;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        authService = new AuthService(redisTemplate, vendorRepository,
                "test-jwt-secret-key-min-32-chars-for-testing!!");
    }

    @Test
    void requestOtp_exceedsMaxRequests_throwsRateLimitExceeded() {
        // Arrange — vendor exists
        when(vendorRepository.existsById("vendor-001")).thenReturn(true);

        // Simulate 4th request (3 = MAX_OTP_REQUESTS)
        // First 3 requests: INCR returns 1, 2, 3 (pass)
        // 4th request: INCR returns 4 (> 3) → throws
        when(valueOperations.increment("otp:request_count:vendor-001"))
                .thenReturn(4L);

        // Act & Assert
        assertThatThrownBy(() -> authService.requestOtp("vendor-001"))
                .isInstanceOf(OtpRateLimitExceededException.class)
                .hasMessageContaining("vendor-001");
    }

    @Test
    void requestOtp_firstRequest_setsExpiry() {
        // Arrange
        when(vendorRepository.existsById("vendor-001")).thenReturn(true);
        when(valueOperations.increment("otp:request_count:vendor-001"))
                .thenReturn(1L);  // First request → set expiry

        // Act
        authService.requestOtp("vendor-001");

        // Assert — TTL set on first request
        verify(redisTemplate).expire("otp:request_count:vendor-001", java.time.Duration.ofMinutes(10));
        // OTP stored
        verify(valueOperations).set(eq("otp:vendor-001"), anyString(), eq(java.time.Duration.ofMinutes(5)));
    }

    @Test
    void requestOtp_secondRequest_doesNotResetExpiry() {
        // Arrange
        when(vendorRepository.existsById("vendor-001")).thenReturn(true);
        when(valueOperations.increment("otp:request_count:vendor-001"))
                .thenReturn(2L);  // Second request → don't set expiry again

        // Act
        authService.requestOtp("vendor-001");

        // Assert — expire not called for non-first requests
        verify(redisTemplate, never()).expire(anyString(), any(java.time.Duration.class));
        // But OTP is still stored
        verify(valueOperations).set(eq("otp:vendor-001"), anyString(), eq(java.time.Duration.ofMinutes(5)));
    }

    @Test
    void requestOtp_atLimit_allowsRequest() {
        // Arrange
        when(vendorRepository.existsById("vendor-001")).thenReturn(true);
        when(valueOperations.increment("otp:request_count:vendor-001"))
                .thenReturn(3L);  // Exactly at limit (3 > 3 is false)

        // Act — should not throw
        authService.requestOtp("vendor-001");

        // Assert
        verify(valueOperations).set(eq("otp:vendor-001"), anyString(), eq(java.time.Duration.ofMinutes(5)));
    }
}
