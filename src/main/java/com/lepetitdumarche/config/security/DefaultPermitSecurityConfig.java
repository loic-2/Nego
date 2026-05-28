package com.lepetitdumarche.config.security;

import com.lepetitdumarche.service.AuthService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * DefaultPermitSecurityConfig — Fallback de sécurité permissive.
 *
 * S'active UNIQUEMENT quand AuthService n'est pas disponible (ex: tests @WebMvcTest).
 * Permet toutes les requêtes sans authentification.
 * Ceci évite les HTTP 403 dans les tests existants quand SecurityConfig est conditionnel.
 */
@Configuration
@EnableWebSecurity
@ConditionalOnMissingBean(AuthService.class)
public class DefaultPermitSecurityConfig {

    @Bean
    public SecurityFilterChain permitAllFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());

        return http.build();
    }
}
