package com.tomato.order.application;

import com.tomato.order.domain.*;
import com.tomato.order.persistence.*;
import com.tomato.order.config.ServiceTokenProvider;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Service
public class OrderService {

    public static final long MAX_ORDER_TOTAL = 1_000_000_000L;

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final RestaurantRepository restaurantRepository;
    private final RequestKeyRepository requestKeyRepository;
    private final OrderAuditRepository orderAuditRepository;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;
    private final ServiceTokenProvider serviceTokenProvider;
    private final MenuService menuService;
    private final RestClient restClient;

    public OrderService(
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            RestaurantRepository restaurantRepository,
            RequestKeyRepository requestKeyRepository,
            OrderAuditRepository orderAuditRepository,
            OutboxRepository outboxRepository,
            ObjectMapper objectMapper,
            JdbcTemplate jdbcTemplate,
            ServiceTokenProvider serviceTokenProvider,
            MenuService menuService) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.restaurantRepository = restaurantRepository;
        this.requestKeyRepository = requestKeyRepository;
        this.orderAuditRepository = orderAuditRepository;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.serviceTokenProvider = serviceTokenProvider;
        this.menuService = menuService;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(2000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public record ItemInput(
            @NotBlank @Size(min = 1, max = 120) String name,
            @Min(1) @Max(100) int quantity,
            @Min(0) long unit_price) {}

    public record DeliveryAddress(
            @DecimalMin("-90.0") @DecimalMax("90.0") double lat,
            @DecimalMin("-180.0") @DecimalMax("180.0") double lng) {}

    public record CreateOrderRequest(
            @NotBlank String restaurant_id,
            @NotNull @Size(min = 1, max = 50) List<@Valid ItemInput> items,
            @NotNull @Valid DeliveryAddress delivery_address) {}

    public record OrderSummaryResponse(String id, String status, long total) {}

    public record OrderDetailResponse(
            String id,
            String status,
            long total,
            String restaurant_id,
            String customer_id,
            String payment_state,
            String assigned_rider_id) {}

    @Transactional
    public OrderSummaryResponse createOrder(
            String customerId, String role, String idempotencyKey, CreateOrderRequest req, String requestId) {
        if (!"CUSTOMER".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only customers can create orders");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key header (1-128 chars) is required");
        }

        String requestHash = canonicalHash(req);
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtext(?), hashtext(?))",
                ps -> {
                    ps.setString(1, customerId);
                    ps.setString(2, idempotencyKey);
                },
                rs -> {
                    rs.next();
                    return null;
                });
        Optional<RequestKey> existingKey = requestKeyRepository.findById(new RequestKeyId(customerId, idempotencyKey));
        if (existingKey.isPresent()) {
            RequestKey rk = existingKey.get();
            if (!rk.getRequestHash().equals(requestHash)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key reused with different payload");
            }
            return deserializeSummary(rk.getResponse());
        }

        Restaurant restaurant = restaurantRepository.findById(req.restaurant_id())
                .filter(Restaurant::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Restaurant not found or inactive"));
        if (restaurant.isMenuRequired()) {
            menuService.checkItems(restaurant.getId(), req.items());
        }

        long total = 0L;
        List<OrderItem> items = new ArrayList<>();
        String orderId = "order_" + UUID.randomUUID();
        for (ItemInput item : req.items()) {
            long lineTotal;
            try {
                lineTotal = Math.multiplyExact((long) item.quantity(), item.unit_price());
                total = Math.addExact(total, lineTotal);
            } catch (ArithmeticException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Order total overflow");
            }
            if (total > MAX_ORDER_TOTAL) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Order total exceeds maximum allowed");
            }
            items.add(new OrderItem("item_" + UUID.randomUUID(), orderId, item.name(), item.quantity(), item.unit_price(), lineTotal));
        }

        Order order = new Order(
                orderId, customerId, restaurant.getId(), total,
                req.delivery_address().lat(), req.delivery_address().lng(),
                restaurant.getPickupLat(), restaurant.getPickupLng());
        orderRepository.save(order);
        orderItemRepository.saveAll(items);

        orderAuditRepository.save(new OrderAudit(
                "audit_" + UUID.randomUUID(), orderId, customerId, null, OrderStatus.PLACED.name(), "Order created"));

        OrderSummaryResponse summary = new OrderSummaryResponse(order.getId(), order.getStatus().name(), order.getTotal());
        requestKeyRepository.save(new RequestKey(customerId, idempotencyKey, requestHash, orderId, toJson(summary)));

        UUID eventId = UUID.randomUUID();
        String corrId = requestId != null && !requestId.isBlank() ? requestId : "req_" + UUID.randomUUID();
        Map<String, Object> envelope = Map.of(
                "eventId", eventId.toString(),
                "type", "order.created",
                "occurredAt", Instant.now().toString(),
                "correlationId", corrId,
                "aggregateId", orderId,
                "aggregateVersion", order.getVersion(),
                "schemaVersion", 1,
                "data", Map.of(
                        "orderId", orderId,
                        "customerId", customerId,
                        "restaurantId", restaurant.getId(),
                        "status", order.getStatus().name(),
                        "total", total,
                        "pickup", Map.of("lat", order.getPickupLat(), "lng", order.getPickupLng()),
                        "dropoff", Map.of("lat", order.getDropoffLat(), "lng", order.getDropoffLng()),
                        "orderVersion", order.getVersion()
                )
        );
        outboxRepository.save(new OutboxEvent(eventId, "order.created", orderId, order.getVersion(),
                "order.created", toJson(envelope), corrId));

        return summary;
    }

    @Transactional(readOnly = true)
    public OrderDetailResponse getOrder(String orderId, String actorId, String actorRole) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

        boolean authorized = switch (actorRole) {
            case "ADMIN" -> true;
            case "CUSTOMER" -> order.getCustomerId().equals(actorId);
            case "RESTAURANT" -> restaurantRepository.findById(order.getRestaurantId())
                    .map(r -> r.getOwnerIdentityId().equals(actorId)).orElse(false);
            case "RIDER" -> isAssignedRider(order, actorId);
            default -> false;
        };

        if (!authorized) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not authorized to access this order");
        }

        return new OrderDetailResponse(
                order.getId(), order.getStatus().name(), order.getTotal(),
                order.getRestaurantId(), order.getCustomerId(),
                order.getPaymentState().name(), order.getAssignedRiderId());
    }

    @SuppressWarnings("unchecked")
    private boolean isAssignedRider(Order order, String riderId) {
        if (riderId.equals(order.getAssignedRiderId())) {
            return true;
        }
        try {
            String token = serviceTokenProvider.issueServiceToken("assignment:read");
            Map<String, Object> response = restClient.get()
                    .uri("http://dispatch:8080/internal/orders/{id}/assignment", order.getId())
                    .header("Authorization", "Bearer " + token)
                    .retrieve()
                    .body(Map.class);
            if (response != null && riderId.equals(response.get("rider_id"))) {
                order.setAssignedRiderId(riderId);
                return true;
            }
            return false;
        } catch (HttpClientErrorException.NotFound e) {
            return false;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dispatch unavailable for assignment check");
        }
    }

    private String canonicalHash(CreateOrderRequest req) {
        StringBuilder sb = new StringBuilder();
        sb.append(req.restaurant_id()).append('|')
                .append(req.delivery_address().lat()).append(',').append(req.delivery_address().lng()).append('|');
        for (ItemInput i : req.items()) {
            sb.append(i.name()).append(':').append(i.quantity()).append(':').append(i.unit_price()).append(';');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("JSON serialization failed", e);
        }
    }

    private OrderSummaryResponse deserializeSummary(String json) {
        try {
            return objectMapper.readValue(json, OrderSummaryResponse.class);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialize stored idempotent response", e);
        }
    }
}
