package com.tomato.order.api;

import com.tomato.order.domain.Order;
import com.tomato.order.persistence.OrderAuditRepository;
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
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/internal/orders")
public class InternalOrderContextController {

    private final OrderRepository orderRepository;
    private final OrderAuditRepository orderAuditRepository;
    private final PublicKey userPublicKey;

    public InternalOrderContextController(
            OrderRepository orderRepository,
            OrderAuditRepository orderAuditRepository,
            @Value("${JWT_USER_PUBLIC_KEY_PATH:/run/secrets/user_jwt_public.pem}") String userKeyPath) {
        this.orderRepository = orderRepository;
        this.orderAuditRepository = orderAuditRepository;
        this.userPublicKey = loadPublicKey(userKeyPath);
    }

    @GetMapping("/{id}/context")
    public Map<String, Object> getOrderContext(
            @PathVariable String id,
            @RequestHeader(value = "X-User-Authorization", required = false) String userAuthHeader,
            HttpServletRequest req) {
        Claims user = authorizeUser(userAuthHeader, req);
        String actorRole = user.get("role", String.class);

        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

        boolean authorized = "ADMIN".equals(actorRole)
                || ("CUSTOMER".equals(actorRole) && order.getCustomerId().equals(user.getSubject()));
        if (!authorized) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not authorized for this order");
        }
        return toContext(order);
    }

    @GetMapping("/latest/context")
    public Map<String, Object> getLatestOrderContext(
            @RequestHeader(value = "X-User-Authorization", required = false) String userAuthHeader,
            HttpServletRequest req) {
        Claims user = authorizeUser(userAuthHeader, req);
        if (!"CUSTOMER".equals(user.get("role", String.class))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only customers have a latest order");
        }
        return orderRepository.findMostRelevantForCustomer(user.getSubject())
                .map(this::toContext)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer has no orders"));
    }

    private Claims authorizeUser(String userAuthHeader, HttpServletRequest req) {
        if (!"order:read".equals(req.getAttribute("serviceScope"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Missing order:read scope");
        }
        if (userAuthHeader == null || !userAuthHeader.startsWith("Bearer ")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing user authorization");
        }
        try {
            return Jwts.parser()
                    .verifyWith(userPublicKey)
                    .requireAudience("tomato-api")
                    .build()
                    .parseSignedClaims(userAuthHeader.substring(7))
                    .getPayload();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid user token");
        }
    }

    private Map<String, Object> toContext(Order order) {
        String status = order.getStatus().name();
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("id", order.getId());
        context.put("customer_id", order.getCustomerId());
        context.put("restaurant_id", order.getRestaurantId());
        context.put("status", status);
        context.put("status_since", orderAuditRepository.findStatusSince(order.getId(), status)
                .orElse(order.getCreatedAt()).toString());
        context.put("payment_state", order.getPaymentState().name());
        context.put("total", order.getTotal());
        context.put("pickup", Map.of("lat", order.getPickupLat(), "lng", order.getPickupLng()));
        context.put("dropoff", Map.of("lat", order.getDropoffLat(), "lng", order.getDropoffLng()));
        context.put("assigned_rider_id", order.getAssignedRiderId() != null ? order.getAssignedRiderId() : "");
        context.put("version", order.getVersion());
        context.put("created_at", order.getCreatedAt().toString());
        context.put("updated_at", order.getUpdatedAt().toString());
        return context;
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
            throw new IllegalStateException("Failed to load user public key from " + pathStr, e);
        }
    }
}
