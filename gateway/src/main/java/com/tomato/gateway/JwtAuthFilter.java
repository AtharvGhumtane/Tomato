package com.tomato.gateway;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;

@Component
public class JwtAuthFilter implements WebFilter, Ordered {

    static final String USER_ID_ATTRIBUTE = "tomato.userId";

    private static final List<String> PUBLIC_PATHS = List.of(
            "/api/auth/login",
            "/api/auth/signup",
            "/api/auth/google",
            "/api/eval/actors",
            "/api/payments/webhook",
            "/docs",
            "/v3/api-docs"
    );

    private final PublicKey userPublicKey;
    private final ApiErrorWriter apiErrorWriter;

    public JwtAuthFilter(
            @Value("${JWT_USER_PUBLIC_KEY_PATH:/run/secrets/user_jwt_public.pem}") String publicKeyPath,
            ApiErrorWriter apiErrorWriter) {
        this.userPublicKey = loadPublicKey(publicKeyPath);
        this.apiErrorWriter = apiErrorWriter;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        var localAddr = exchange.getRequest().getLocalAddress();
        if (localAddr != null && localAddr.getPort() == 8081 && "/actuator/health".equals(path)) {
            return chain.filter(exchange);
        }
        if (PUBLIC_PATHS.stream().anyMatch(path::startsWith)) {
            return chain.filter(exchange);
        }

        String authHeader = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return apiErrorWriter.write(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                    "A valid bearer token is required");
        }

        String token = authHeader.substring(7);
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(userPublicKey)
                    .requireAudience("tomato-api")
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            if (claims.getSubject() == null || claims.get("role", String.class) == null) {
                return apiErrorWriter.write(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                        "A valid bearer token is required");
            }
            // Every public request passes here, so new endpoints are covered too
            HttpMethod method = exchange.getRequest().getMethod();
            if (Boolean.TRUE.equals(claims.get("read_only", Boolean.class))
                    && method != HttpMethod.GET && method != HttpMethod.HEAD) {
                return apiErrorWriter.write(exchange, HttpStatus.FORBIDDEN, "FORBIDDEN", "This is a view-only account");
            }
            exchange.getAttributes().put(USER_ID_ATTRIBUTE, claims.getSubject());
        } catch (Exception e) {
            return apiErrorWriter.write(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                    "A valid bearer token is required");
        }

        return chain.filter(exchange);
    }

    private PublicKey loadPublicKey(String pathStr) {
        try {
            Path path = Path.of(pathStr);
            // Only the test build sets this property. Otherwise a missing key must stop the service: a random
            // key would start normally and then reject every token.
            if (!Files.exists(path) && Boolean.getBoolean("tomato.generate-missing-keys")) {
                return Jwts.SIG.RS256.keyPair().build().getPublic();
            }
            String pem = Files.readString(path)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] decoded = Base64.getDecoder().decode(pem);
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decoded));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load RSA public key from " + pathStr, e);
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }
}
