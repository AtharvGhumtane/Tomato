package com.tomato.tracking.api;

import com.tomato.tracking.application.SubscriptionRegistry;
import com.tomato.tracking.application.TrackingService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

@RestController
@RequestMapping("/api/orders")
public class TrackingController {

    private final TrackingService trackingService;
    private final SubscriptionRegistry subscriptionRegistry;
    private final PublicKey userPublicKey;

    public TrackingController(
            TrackingService trackingService,
            SubscriptionRegistry subscriptionRegistry,
            @Value("${JWT_USER_PUBLIC_KEY_PATH:/run/secrets/user_jwt_public.pem}") String userKeyPath) {
        this.trackingService = trackingService;
        this.subscriptionRegistry = subscriptionRegistry;
        this.userPublicKey = loadPublicKey(userKeyPath);
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter trackOrder(
            @PathVariable String id,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authHeader,
            HttpServletRequest req,
            HttpServletResponse resp) {
        // Check Order authorization & build initial snapshot BEFORE opening SSE stream
        TrackingService.TrackingSnapshot snapshot = trackingService.getAuthorizedSnapshot(id, authHeader);

        resp.setHeader("Cache-Control", "no-cache");
        resp.setHeader("X-Accel-Buffering", "no");

        Instant exp = extractExpiration(authHeader);
        return subscriptionRegistry.register(id, exp, snapshot);
    }

    private Instant extractExpiration(String authHeader) {
        try {
            Claims claims = Jwts.parser().verifyWith(userPublicKey).build()
                    .parseSignedClaims(authHeader.substring(7)).getPayload();
            Date exp = claims.getExpiration();
            return exp != null ? exp.toInstant() : Instant.now().plusSeconds(3600);
        } catch (Exception e) {
            return Instant.now().plusSeconds(3600);
        }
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
            throw new IllegalStateException("Failed to load RSA public key", e);
        }
    }
}
