package com.tomato.gateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewaySecurityTest {

    @LocalServerPort
    private int port;

    private WebTestClient webTestClient;

    @BeforeEach
    void setUp() {
        this.webTestClient = WebTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .responseTimeout(Duration.ofSeconds(30)) // looking up a service that is not running can be slow
                .build();
    }

    @Test
    void internalPathIsBlocked() {
        webTestClient.get().uri("/internal/restaurants")
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody().jsonPath("$.error.code").isEqualTo("NOT_FOUND");
    }

    @Test
    void actuatorPathIsBlocked() {
        webTestClient.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void missingTokenReturns401() {
        webTestClient.get().uri("/api/orders/order_123")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody().jsonPath("$.error.code").isEqualTo("UNAUTHORIZED");
    }

    @Test
    void tamperedTokenReturns401() {
        webTestClient.get().uri("/api/orders/order_123")
                .header("Authorization", "Bearer invalid.tampered.token")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void signUpAndGoogleLoginNeedNoTokenButProfilesDo() {
        for (String path : List.of("/api/auth/signup", "/api/auth/google/finish")) {
            // The services are not running here, so passing the filter ends in a gateway error instead of 401
            webTestClient.post().uri(path).exchange().expectStatus().is5xxServerError();
        }
        for (String path : List.of("/api/auth/me", "/api/admin/applications", "/api/restaurants/mine")) {
            webTestClient.get().uri(path).exchange().expectStatus().isUnauthorized();
        }
        for (String path : List.of("/api/auth/roles", "/api/auth/switch", "/api/auth/me/password", "/api/orders/o1/review")) {
            webTestClient.post().uri(path).exchange().expectStatus().isUnauthorized();
        }
    }

    @Test
    void docsEndpointReturns200() {
        webTestClient.get().uri("/docs")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void browserPreflightWorksForAllowedOriginsOnly() {
        webTestClient.options().uri("/api/orders")
                .header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,idempotency-key,content-type")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:3000");
        webTestClient.options().uri("/api/orders")
                .header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "POST")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void errorsAreReadableByAllowedOrigins() {
        webTestClient.get().uri("/api/orders/order_123")
                .header("Origin", "http://localhost:3000")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:3000");
    }

    @Test
    void missingKeyFileStopsStartup() {
        String property = "tomato.generate-missing-keys";
        String previous = System.clearProperty(property);
        try {
            assertThrows(IllegalStateException.class, () -> new JwtAuthFilter("/nonexistent.pem", null));
        } finally {
            if (previous != null) System.setProperty(property, previous);
        }
    }
}
