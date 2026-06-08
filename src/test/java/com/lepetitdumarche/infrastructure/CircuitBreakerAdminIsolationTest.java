package com.lepetitdumarche.infrastructure;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Story 3.8 AC-4 : Vérifie que les endpoints admin Epic 3 sont isolés
 * du circuit breaker LLM. Même quand le LLM est en panne, les endpoints
 * admin doivent rester fonctionnels (pas de dépendance LLM).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DisplayName("Epic 3 — Circuit Breaker LLM Isolation (Story 3.8 AC-4)")
class CircuitBreakerAdminIsolationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15-alpine")
            .withDatabaseName("lepetit_test")
            .withUsername("lepetit")
            .withPassword("lepetit");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.cache.type", () -> "redis");
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
        registry.add("spring.autoconfigure.exclude",
                () -> "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    private static final String VENDOR_ID = "vendor_001";

    @BeforeAll
    static void verifyContainersRunning() {
        assertThat(postgres.isRunning()).as("PostgreSQL doit être démarré").isTrue();
        assertThat(redis.isRunning()).as("Redis doit être démarré").isTrue();
    }

    @Test
    @DisplayName("AC-4.1: Admin session status — pas de dépendance LLM")
    void adminSessionStatus_NoLlmDependency() {
        // Cet endpoint est purement DB/Redis — doit fonctionner sans LLM
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/v1/admin/session/status?vendorId=" + VENDOR_ID, Map.class);

        // Ne doit pas retourner 503 (service LLM unavailable)
        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        // Accepte 200 ou 404 (vendor absent), jamais 500
        assertThat(response.getStatusCode().is5xxServerError()).isFalse();
    }

    @Test
    @DisplayName("AC-4.2: City validate — pas de dépendance LLM")
    void cityValidate_NoLlmDependency() {
        Map<String, String> body = Map.of(
                "vendorId", VENDOR_ID,
                "deliveryAddress", "Yaoundé"
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, String>> request = new HttpEntity<>(body, headers);

        ResponseEntity<Map> response = restTemplate.postForEntity(
                "/api/v1/cities/validate", request, Map.class);

        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getStatusCode().is5xxServerError()).isFalse();
    }

    @Test
    @DisplayName("AC-4.3: Mute status — pas de dépendance LLM")
    void muteStatus_NoLlmDependency() {
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/v1/admin/mute/status?vendorId=" + VENDOR_ID, Map.class);

        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getStatusCode().is5xxServerError()).isFalse();
    }

    @Test
    @DisplayName("AC-4.4: Vendor by phone — pas de dépendance LLM")
    void vendorByPhone_NoLlmDependency() {
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/v1/admin/vendor-by-phone?phone=%2B237670000001", Map.class);

        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getStatusCode().is5xxServerError()).isFalse();
    }

    @Test
    @DisplayName("AC-4.5: Health endpoints — toujours OK indépendamment LLM")
    void healthEndpoints_AlwaysOk() {
        ResponseEntity<Map> health = restTemplate.getForEntity("/actuator/health", Map.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> readiness = restTemplate.getForEntity(
                "/actuator/health/readiness", Map.class);
        assertThat(readiness.getStatusCode().is2xxSuccessful()).isTrue();

        ResponseEntity<Map> liveness = restTemplate.getForEntity(
                "/actuator/health/liveness", Map.class);
        assertThat(liveness.getStatusCode().is2xxSuccessful()).isTrue();
    }

    @Test
    @DisplayName("AC-4.6: Prometheus metrics — accessibles sans LLM, customs présentes")
    void prometheusMetrics_Accessible() {
        ResponseEntity<String> response = restTemplate.getForEntity(
                "/actuator/prometheus", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        // Vérifier que les deux métriques custom sont présentes
        assertThat(response.getBody()).contains("custom.errors.total");
        assertThat(response.getBody()).contains("custom.admin.sessions.active");
    }
}
