package com.tomato.aisupport.config;

import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

@Component
public class ServiceTokenProvider {

    private final PrivateKey servicePrivateKey;

    public ServiceTokenProvider(
            @Value("${SERVICE_JWT_PRIVATE_KEY_PATH:/run/secrets/service_jwt_private.pem}") String keyPath) {
        this.servicePrivateKey = loadPrivateKey(keyPath);
    }

    public String issueServiceToken(String scope) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("tomato-ai-support")
                .subject("ai-support")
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
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load RSA private key from " + pathStr, e);
        }
    }
}
