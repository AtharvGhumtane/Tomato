package com.tomato.order.api;

import com.tomato.order.domain.Order;
import com.tomato.order.persistence.OrderRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;

@RestController
@RequestMapping("/internal/orders")
public class InternalOrderContextController {

    private final OrderRepository orderRepository;
    private final PublicKey userPublicKey;

    public InternalOrderContextController(
            OrderRepository orderRepository,
            @Value("${JWT_USER_PUBLIC_KEY_PATH:/run/secrets/user_jwt_public.pem}") String userKeyPath) {
        this.orderRepository = orderRepository;
        this.userPublicKey = loadPublicKey(userKeyPath);
    }

    @GetMapping("/{id}/context")
    public Map<String, Object> getOrderContext(
            @PathVariable String id,
            @RequestHeader(value = "X-User-Authorization", required = false) String userAuthHeader,
            HttpServletRequest req) {
        String scope = (String) req.getAttribute("serviceScope");
        if (!"order:read".equals(scope)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Missing order:read scope");
        }
        if (userAuthHeader == null || !userAuthHeader.startsWith("Bearer ")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing user authorization");
        }

        Claims userClaims;
        try {
            userClaims = Jwts.parser()
                    .verifyWith(userPublicKey)
                    .requireAudience("tomato-api")
                    .build()
                    .parseSignedClaims(userAuthHeader.substring(7))
                    .getPayload();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid user token");
        }

        String actorId = userClaims.getSubject();
        String actorRole = userClaims.get("role", String.class);

        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

        boolean authorized = "ADMIN".equals(actorRole)
                || ("CUSTOMER".equals(actorRole) && order.getCustomerId().equals(actorId));
        if (!authorized) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not authorized for this order");
        }

        return Map.of(
                "id", order.getId(),
                "customer_id", order.getCustomerId(),
                "restaurant_id", order.getRestaurantId(),
                "status", order.getStatus().name(),
                "total", order.getTotal(),
                "dropoff", Map.of("lat", order.getDropoffLat(), "lng", order.getDropoffLng()),
                "assigned_rider_id", order.getAssignedRiderId() != null ? order.getAssignedRiderId() : "",
                "version", order.getVersion(),
                "updated_at", order.getUpdatedAt().toString()
        );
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
            throw new IllegalStateException("Failed to load user public key from " + pathStr, e);
        }
    }
}
