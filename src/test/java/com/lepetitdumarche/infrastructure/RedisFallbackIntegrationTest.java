package com.lepetitdumarche.infrastructure;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Story 3.8 AC-3 : Test de résilience Redis → PostgreSQL fallback.
 * Vérifie que les endpoints Epic 3 critiques restent opérationnels
 * même quand Redis est indisponible (NFR-8: <1% error rate).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestMethodOrder(MethodOrderer.MethodName.class)
@DisplayName("Epic 3 — Redis Fallback → PostgreSQL (Story 3.8 AC-3)")
class RedisFallbackIntegrationTest {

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
        registry.add("spring.data.redis.timeout", () -> "500ms");
        registry.add("spring.data.redis.connect-timeout", () -> "500ms");
        // Disable security for integration tests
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

    @BeforeEach
    void ensureRedisRunning() {
        if (!redis.isRunning()) {
            redis.start();
        }
    }

    @Test
    @DisplayName("AC-3.1: Health endpoint OK quand Redis est UP")
    void healthEndpointOk_RedisUp() {
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/actuator/health", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsKey("status");
    }

    @Test
    @DisplayName("AC-3.2: Cities endpoint répond sans Redis (fallback DB)")
    void citiesEndpoint_RespondsWithoutRedis() throws Exception {
        // GIVEN Redis est arrêté
        redis.stop();
        assertThat(redis.isRunning()).as("Redis doit être arrêté").isFalse();
        // Attendre que le conteneur soit complètement arrêté
        Thread.sleep(500);

        // WHEN on appelle GET /api/v1/cities/vendor_001
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/v1/cities/" + VENDOR_ID, Map.class);

        // THEN le service répond depuis PostgreSQL (200 ou 404 si vendor absent, pas 500)
        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getStatusCode().is2xxSuccessful()
                || response.getStatusCode() == HttpStatus.NOT_FOUND).isTrue();
    }

    @Test
    @DisplayName("AC-3.3: Admin session status répond sans Redis")
    void adminSessionStatus_RespondsWithoutRedis() {
        redis.stop();

        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/v1/admin/session/status?vendorId=" + VENDOR_ID, Map.class);

        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("AC-3.4: City validate POST répond sans Redis")
    void cityValidate_RespondsWithoutRedis() {
        redis.stop();

        Map<String, String> body = Map.of(
                "vendorId", VENDOR_ID,
                "deliveryAddress", "Yaoundé, Mendong"
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, String>> request = new HttpEntity<>(body, headers);

        ResponseEntity<Map> response = restTemplate.postForEntity(
                "/api/v1/cities/validate", request, Map.class);

        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("AC-3.5: Mute status GET répond sans Redis")
    void muteStatus_RespondsWithoutRedis() {
        redis.stop();

        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/v1/admin/mute/status?vendorId=" + VENDOR_ID, Map.class);

        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("AC-3.6: Secret command detect POST répond sans Redis")
    void secretCommandDetect_RespondsWithoutRedis() {
        redis.stop();

        Map<String, String> body = Map.of(
                "vendorId", VENDOR_ID,
                "phoneNumber", "+237670000001",
                "messageText", "Bonjour, prix du riz?"
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, String>> request = new HttpEntity<>(body, headers);

        ResponseEntity<Map> response = restTemplate.postForEntity(
                "/api/v1/messages/secret-detect", request, Map.class);

        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("AC-3.7: Vendor by phone lookup répond sans Redis")
    void vendorByPhone_RespondsWithoutRedis() {
        redis.stop();

        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/api/v1/admin/vendor-by-phone?phone=%2B237670000001", Map.class);

        assertThat(response.getStatusCode()).isNotEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    @Test
    @DisplayName("AC-3.8: Après redémarrage Redis, les endpoints fonctionnent")
    void afterRedisRestart_EndpointsFunctional() {
        // Arrêter puis redémarrer Redis
        redis.stop();
        redis.start();
        assertThat(redis.isRunning()).as("Redis doit être redémarré").isTrue();

        // Vérifier que health check fonctionne
        ResponseEntity<Map> response = restTemplate.getForEntity(
                "/actuator/health", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @AfterEach
    void restartRedisIfNeeded() {
        if (!redis.isRunning()) {
            redis.start();
        }
    }
}
