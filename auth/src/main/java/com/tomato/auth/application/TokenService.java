package com.tomato.auth.application;

import com.tomato.auth.domain.Role;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

@Service
public class TokenService {

    private final PrivateKey userPrivateKey;
    private final PrivateKey servicePrivateKey;

    public TokenService(
            @Value("${JWT_USER_PRIVATE_KEY_PATH:/run/secrets/user_jwt_private.pem}") String userKeyPath,
            @Value("${SERVICE_JWT_PRIVATE_KEY_PATH:/run/secrets/service_jwt_private.pem}") String serviceKeyPath) {
        this.userPrivateKey = loadPrivateKey(userKeyPath);
        this.servicePrivateKey = loadPrivateKey(serviceKeyPath);
    }

    public String issueUserToken(String actorId, Role role) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("tomato-auth")
                .subject(actorId)
                .audience().add("tomato-api").and()
                .claim("role", role.name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(3600)))
                .signWith(userPrivateKey, Jwts.SIG.RS256)
                .compact();
    }

    public String issueServiceToken(String scope) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("tomato-auth")
                .subject("auth")
                .audience().add("tomato-internal").and()
                .claim("scope", scope)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(60)))
                .signWith(servicePrivateKey, Jwts.SIG.RS256)
                .compact();
    }

    private PrivateKey loadPrivateKey(String pathStr) {
        try {
            Path path = Path.of(pathStr);
            // Only the test build sets this property. Otherwise a missing key must stop the service: a random
            // key would start normally and then reject every token.
            if (!Files.exists(path) && Boolean.getBoolean("tomato.generate-missing-keys")) {
                return Jwts.SIG.RS256.keyPair().build().getPrivate();
            }
            String pem = Files.readString(path)
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] decoded = Base64.getDecoder().decode(pem);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(decoded));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load RSA private key from " + pathStr, e);
        }
    }
}
