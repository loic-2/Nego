package com.lepetitdumarche.service;

import com.lepetitdumarche.exception.*;
import com.lepetitdumarche.repository.VendorRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.UUID;

/**
 * AuthService — OTP generation, verification, and JWT token management.
 *
 * Story 1.4 — AC-2 : Endpoints OTP request + verify.
 * NFR-12 : OTP-based authentication.
 * NFR-14 : ZERO OTP values in logs.
 */
@Slf4j
@Service
public class AuthService {

    private static final Duration OTP_TTL = Duration.ofMinutes(5);
    private static final Duration REQUEST_WINDOW = Duration.ofMinutes(10);
    private static final int MAX_OTP_REQUESTS = 3;
    private static final int MAX_VERIFY_ATTEMPTS = 3;
    private static final long JWT_EXPIRY_SECONDS = 86400L; // 24h

    private static final String OTP_KEY_PREFIX = "otp:";
    private static final String OTP_REQUEST_COUNT_PREFIX = "otp:request_count:";
    private static final String OTP_ATTEMPTS_SUFFIX = ":attempts";

    private final SecureRandom secureRandom = new SecureRandom();
    private final StringRedisTemplate redisTemplate;
    private final VendorRepository vendorRepository;
    private final SecretKey jwtSecretKey;

    public AuthService(StringRedisTemplate redisTemplate,
                       VendorRepository vendorRepository,
                       @Value("${otp.jwt.secret}") String jwtSecret) {
        this.redisTemplate = redisTemplate;
        this.vendorRepository = vendorRepository;
        if (jwtSecret == null || jwtSecret.isBlank() || jwtSecret.length() < 32) {
            throw new IllegalStateException("OTP_JWT_SECRET must be at least 32 characters");
        }
        this.jwtSecretKey = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Request an OTP for the given vendor.
     * Checks vendor existence, rate limit, generates 6-digit OTP, stores in Redis.
     *
     * @param vendorId the vendor identifier
     * @throws VendorNotFoundException if vendor does not exist
     * @throws OtpRateLimitExceededException if > 3 requests in 10 minutes
     */
    public void requestOtp(String vendorId) {
        // 1. Check vendor exists
        if (!vendorRepository.existsById(vendorId)) {
            throw new VendorNotFoundException(vendorId);
        }

        // 2. Check rate limit: max 3 OTP requests per 10 minutes
        String countKey = OTP_REQUEST_COUNT_PREFIX + vendorId;
        Long currentCount = null;
        try {
            currentCount = redisTemplate.opsForValue().increment(countKey);
        } catch (Exception e) {
            log.error("Redis KO — OTP rate limit bypassed for vendorId={}", vendorId);
        }
        if (currentCount != null && currentCount == 1) {
            redisTemplate.expire(countKey, REQUEST_WINDOW);
        }
        if (currentCount != null && currentCount > MAX_OTP_REQUESTS) {
            log.warn("OTP rate limit exceeded: vendorId={}", vendorId);
            throw new OtpRateLimitExceededException(vendorId);
        }

        // 3. Generate 6-digit OTP using SecureRandom (NFR-12)
        String otpCode = String.format("%06d", secureRandom.nextInt(1_000_000));

        // 4. Store in Redis: otp:{vendorId} = code (TTL 5min)
        String otpKey = OTP_KEY_PREFIX + vendorId;
        redisTemplate.opsForValue().set(otpKey, otpCode, OTP_TTL);

        // NFR-14: NEVER log the OTP code
        log.info("OTP requested: vendorId={}", vendorId);
    }

    /**
     * Verify an OTP code for the given vendor.
     * Returns a JWT token on success.
     *
     * @param vendorId the vendor identifier
     * @param otpCode  the 6-digit OTP code to verify
     * @return JWT token string on success
     * @throws OtpExpiredException if OTP key absent (expired or never requested)
     * @throws OtpInvalidException if OTP code does not match
     * @throws OtpLockedException  if max verify attempts exceeded
     */
    public String verifyOtp(String vendorId, String otpCode) {
        String otpKey = OTP_KEY_PREFIX + vendorId;
        String storedOtp = null;
        try {
            storedOtp = redisTemplate.opsForValue().get(otpKey);
        } catch (Exception e) {
            log.error("Redis KO during OTP verify for vendorId={}", vendorId);
            throw new OtpExpiredException(vendorId);
        }

        if (storedOtp == null) {
            log.warn("OTP verify failed — expired or missing: vendorId={}", vendorId);
            throw new OtpExpiredException(vendorId);
        }

        // Track verification attempts via the OTP key's metadata
        String attemptsKey = otpKey + OTP_ATTEMPTS_SUFFIX;
        Long attempts = null;
        try {
            attempts = redisTemplate.opsForValue().increment(attemptsKey);
        } catch (Exception e) {
            log.error("Redis KO — cannot track OTP attempts for vendorId={}", vendorId);
            throw new OtpExpiredException(vendorId);
        }
        if (attempts != null && attempts == 1) {
            redisTemplate.expire(attemptsKey, OTP_TTL);
        }

        if (attempts != null && attempts > MAX_VERIFY_ATTEMPTS) {
            // Lockout: delete OTP to force re-request
            redisTemplate.delete(otpKey);
            redisTemplate.delete(attemptsKey);
            log.warn("OTP locked — too many attempts: vendorId={}", vendorId);
            throw new OtpLockedException(vendorId);
        }

        if (attempts == null || !storedOtp.equals(otpCode)) {
            int remaining = MAX_VERIFY_ATTEMPTS - attempts.intValue();
            log.warn("OTP verify failed — invalid code: vendorId={}", vendorId);
            throw new OtpInvalidException(vendorId, Math.max(0, remaining));
        }

        // Success: delete OTP (single-use) and generate JWT
        redisTemplate.delete(otpKey);
        redisTemplate.delete(attemptsKey);

        String token = generateJwt(vendorId);
        log.info("OTP verified: vendorId={}", vendorId);
        return token;
    }

    /**
     * Generate a JWT token for the given vendor (24h expiry).
     * Claims: vendorId, iat, exp, jti (UUID for revocation).
     */
    private String generateJwt(String vendorId) {
        Instant now = Instant.now();
        return Jwts.builder()
            .claim("vendorId", vendorId)
            .id(UUID.randomUUID().toString())
            .issuedAt(Date.from(now))
            .expiration(Date.from(now.plus(JWT_EXPIRY_SECONDS, ChronoUnit.SECONDS)))
            .signWith(jwtSecretKey)
            .compact();
    }

    /**
     * Get the JWT secret key used for token verification.
     */
    public SecretKey getJwtSecretKey() {
        return jwtSecretKey;
    }
}
