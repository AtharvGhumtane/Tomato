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

    public JwtVerificationFilter(
            @Value("${JWT_USER_PUBLIC_KEY_PATH:/run/secrets/user_jwt_public.pem}") String userKeyPath) {
        this.userPublicKey = loadPublicKey(userKeyPath);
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
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            return;
        }

        try {
            Claims claims = Jwts.parser().verifyWith(userPublicKey).requireAudience("tomato-api").build()
                    .parseSignedClaims(auth.substring(7)).getPayload();
            request.setAttribute("actorId", claims.getSubject());
            request.setAttribute("actorRole", claims.get("role", String.class));
            chain.doFilter(request, response);
        } catch (Exception e) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
        }
    }

    private PublicKey loadPublicKey(String pathStr) {
        try {
            Path path = Path.of(pathStr);
            if (!Files.exists(path)) {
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
