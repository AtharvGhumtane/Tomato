package com.tomato.auth.application;

import com.tomato.auth.domain.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

@Service
public class TokenService {

    public static final long USER_TOKEN_SECONDS = 3600;

    public record Actor(String id, Role role, boolean readOnly) {}

    private final PrivateKey userPrivateKey;
    private final PublicKey userPublicKey;
    private final PrivateKey servicePrivateKey;

    public TokenService(
            @Value("${JWT_USER_PRIVATE_KEY_PATH:/run/secrets/user_jwt_private.pem}") String userKeyPath,
            @Value("${SERVICE_JWT_PRIVATE_KEY_PATH:/run/secrets/service_jwt_private.pem}") String serviceKeyPath) {
        this.userPrivateKey = loadPrivateKey(userKeyPath);
        this.userPublicKey = publicKeyOf(userPrivateKey);
        this.servicePrivateKey = loadPrivateKey(serviceKeyPath);
    }

    public String issueUserToken(String actorId, Role role) {
        return issueUserToken(actorId, role, false);
    }

    /** With {@code readOnly} the gateway lets this token read, but refuses every change. */
    public String issueUserToken(String actorId, Role role, boolean readOnly) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("tomato-auth")
                .subject(actorId)
                .audience().add("tomato-api").and()
                .claim("role", role.name())
                .claim("read_only", readOnly ? true : null)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(USER_TOKEN_SECONDS)))
                .signWith(userPrivateKey, Jwts.SIG.RS256)
                .compact();
    }

    /** Reads the "Bearer" header of a logged-in user. */
    public Actor readUserToken(String authorization) {
        try {
            Claims claims = Jwts.parser().verifyWith(userPublicKey).requireAudience("tomato-api").build()
                    .parseSignedClaims(authorization.substring("Bearer ".length())).getPayload();
            return new Actor(claims.getSubject(), Role.valueOf(claims.get("role", String.class)),
                    Boolean.TRUE.equals(claims.get("read_only", Boolean.class)));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "A valid bearer token is required");
        }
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

    private static PublicKey publicKeyOf(PrivateKey privateKey) {
        try {
            RSAPrivateCrtKey key = (RSAPrivateCrtKey) privateKey;
            return KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent()));
        } catch (Exception e) {
            throw new IllegalStateException("The user key must be an RSA private key", e);
        }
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
