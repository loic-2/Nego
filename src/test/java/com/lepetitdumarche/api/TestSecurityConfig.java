package com.lepetitdumarche.api;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * TestSecurityConfig — Override de sécurité pour les tests @WebMvcTest existants.
 *
 * Permet toutes les requêtes sans authentification.
 * Évite les HTTP 403 introduits par Spring Security dans Story 1.4.
 * La vraie sécurité (OTP + JWT) est testée séparément dans les tests d'intégration.
 */
@TestConfiguration
public class TestSecurityConfig {

    @Bean
    public SecurityFilterChain testSecurityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }
}
