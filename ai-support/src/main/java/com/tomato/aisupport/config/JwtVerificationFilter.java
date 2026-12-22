package com.tomato.aisupport.config;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import com.tomato.aisupport.exception.ApiErrorWriter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

@Component
public class JwtVerificationFilter extends OncePerRequestFilter {

    private final PublicKey userPublicKey;
    private final ObjectMapper objectMapper;

    public JwtVerificationFilter(
            @Value("${JWT_USER_PUBLIC_KEY_PATH:/run/secrets/user_jwt_public.pem}") String userKeyPath,
            ObjectMapper objectMapper) {
        this.userPublicKey = loadPublicKey(userKeyPath);
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (path.startsWith("/actuator") || path.startsWith("/v3/api-docs")) {
            chain.doFilter(request, response);
            return;
        }

        String auth = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (auth == null || !auth.startsWith("Bearer ")) {
            ApiErrorWriter.write(request, response, objectMapper, HttpStatus.UNAUTHORIZED.value(),
                    "UNAUTHORIZED", "A valid bearer token is required");
            return;
        }

        try {
            Claims claims = Jwts.parser().verifyWith(userPublicKey).requireAudience("tomato-api").build()
                    .parseSignedClaims(auth.substring(7)).getPayload();
            request.setAttribute("actorId", claims.getSubject());
            request.setAttribute("actorRole", claims.get("role", String.class));
        } catch (Exception e) {
            ApiErrorWriter.write(request, response, objectMapper, HttpStatus.UNAUTHORIZED.value(),
                    "UNAUTHORIZED", "A valid bearer token is required");
            return;
        }
        chain.doFilter(request, response);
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
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pem)));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load RSA public key from " + pathStr, e);
        }
    }
}
