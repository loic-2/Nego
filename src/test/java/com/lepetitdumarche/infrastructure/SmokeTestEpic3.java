package com.lepetitdumarche.infrastructure;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Story 3.8 AC-7 : Smoke tests post-déploiement Epic 3.
 * Tests rapides (<30s) à exécuter après chaque déploiement pour valider
 * que les endpoints critiques Epic 3 sont opérationnels.
 *
 * Usage: mvn test -Dtest=SmokeTestEpic3 -DfailIfNoTests=false
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Tag("smoke")
@DisplayName("Epic 3 — Smoke Tests Post-Déploiement (Story 3.8 AC-7)")
class SmokeTestEpic3 {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    @DisplayName("SMOKE: Health endpoint UP")
    void healthEndpoint_Up() {
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/actuator/health", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("SMOKE: Readiness probe OK")
    void readinessProbe_Ok() {
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/actuator/health/readiness", Map.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
    }

    @Test
    @DisplayName("SMOKE: Liveness probe OK")
    void livenessProbe_Ok() {
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/actuator/health/liveness", Map.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
    }

    @Test
    @DisplayName("SMOKE: Prometheus metrics accessibles")
    void prometheusMetrics_Accessible() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "/actuator/prometheus", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody()).contains("custom.errors.total");
        assertThat(response.getBody()).contains("custom.admin.sessions.active");
    }

    @Test
    @DisplayName("SMOKE: Admin session status endpoint répond")
    void adminSessionStatus_Responds() {
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/v1/admin/session/status?vendorId=vendor_001", Map.class);
        // Peut retourner 200 ou 404 (vendor absent), mais pas 500
        assertThat(response.getStatusCode().is5xxServerError()).isFalse();
    }

    @Test
    @DisplayName("SMOKE: City validation endpoint répond")
    void cityValidation_Responds() {
        Map<String, String> body = Map.of(
                "vendorId", "vendor_001",
                "deliveryAddress", "Yaoundé"
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, String>> request = new HttpEntity<>(body, headers);

        ResponseEntity<Map> response = restTemplate.postForEntity(
                "/api/v1/cities/validate", request, Map.class);
        assertThat(response.getStatusCode().is5xxServerError()).isFalse();
    }

    @Test
    @DisplayName("SMOKE: City list endpoint répond")
    void cityList_Responds() {
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/v1/cities/vendor_001", Map.class);
        assertThat(response.getStatusCode().is5xxServerError()).isFalse();
    }

    @Test
    @DisplayName("SMOKE: Metrics endpoint accessible")
    void metricsEndpoint_Accessible() {
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/actuator/metrics", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsKey("names");
    }
}
