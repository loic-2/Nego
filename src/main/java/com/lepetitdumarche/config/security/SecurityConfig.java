package com.lepetitdumarche.config.security;

import com.lepetitdumarche.service.AuthService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * SecurityConfig — Configuration Spring Security pour Story 1.4.
 *
 * Fournit deux SecurityFilterChain selon la disponibilité d'AuthService :
 * - Avec AuthService : OTP + JWT + Rate Limiting (production)
 * - Sans AuthService : permitAll (tests @WebMvcTest)
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    @Order(1)
    @ConditionalOnBean(AuthService.class)
    public SecurityFilterChain secureFilterChain(HttpSecurity http,
                                                  AuthService authService) throws Exception {
        OtpAuthenticationFilter otpFilter = new OtpAuthenticationFilter(authService);
        RateLimitingFilter rateLimitFilter = new RateLimitingFilter();

        http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(
                    "/actuator/health",
                    "/actuator/health/**",
                    "/actuator/info",
                    "/actuator/prometheus",
                    "/actuator/metrics",
                    "/api/v1/auth/request-otp",
                    "/api/v1/auth/verify-otp"
                ).permitAll()
                .anyRequest().authenticated()
            )
            .addFilterBefore(otpFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(rateLimitFilter, OtpAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain defaultPermitAllFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());

        return http.build();
    }
}
