package com.tomato.gateway;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ViewOnlyTokenTest {

    @TempDir
    Path dir;

    @Test
    void viewOnlyTokensCanReadButNeverChangeAnything() throws Exception {
        KeyPair keys = Jwts.SIG.RS256.keyPair().build();
        Path publicKey = Files.writeString(dir.resolve("user.pem"), "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----\n");
        JwtAuthFilter filter = new JwtAuthFilter(publicKey.toString(), new ApiErrorWriter(new ObjectMapper()));

        for (String path : List.of("/api/orders", "/api/admin/applications", "/api/admin/dispatch/surge")) {
            assertNull(send(filter, HttpMethod.GET, path, token(keys, true)).getResponse().getStatusCode(), path);
        }
        for (HttpMethod method : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
            for (String path : List.of("/api/orders/o1/status", "/api/admin/applications/a1/decision",
                    "/api/admin/reviews/r1/visibility", "/api/something/new")) {
                MockServerWebExchange refused = send(filter, method, path, token(keys, true));
                assertEquals(HttpStatus.FORBIDDEN, refused.getResponse().getStatusCode(), method + " " + path);
                assertTrue(refused.getResponse().getBodyAsString().block().contains("view-only"));
                assertNull(send(filter, method, path, token(keys, false)).getResponse().getStatusCode(), "Real admins still can");
            }
        }
    }

    private static String token(KeyPair keys, boolean readOnly) {
        return Jwts.builder().subject("admin").audience().add("tomato-api").and().claim("role", "ADMIN")
                .claim("read_only", readOnly ? true : null).signWith(keys.getPrivate()).compact();
    }

    private static MockServerWebExchange send(JwtAuthFilter filter, HttpMethod method, String path, String token) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.method(method, path).header("Authorization", "Bearer " + token));
        filter.filter(exchange, passed -> Mono.empty()).block();
        return exchange;
    }
}
