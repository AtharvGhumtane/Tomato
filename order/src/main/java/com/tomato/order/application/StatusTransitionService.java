package com.tomato.order.application;

import com.tomato.order.config.ServiceTokenProvider;
import com.tomato.order.domain.*;
import com.tomato.order.persistence.OrderAuditRepository;
import com.tomato.order.persistence.OrderRepository;
import com.tomato.order.persistence.OutboxRepository;
import com.tomato.order.persistence.RestaurantRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class StatusTransitionService {

    private final OrderRepository orderRepository;
    private final RestaurantRepository restaurantRepository;
    private final OrderAuditRepository orderAuditRepository;
    private final OutboxRepository outboxRepository;
    private final ServiceTokenProvider serviceTokenProvider;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final TransactionTemplate transactionTemplate;
    private final String dispatchBaseUrl;

    public StatusTransitionService(
            OrderRepository orderRepository,
            RestaurantRepository restaurantRepository,
            OrderAuditRepository orderAuditRepository,
            OutboxRepository outboxRepository,
            ServiceTokenProvider serviceTokenProvider,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            @Value("${DISPATCH_BASE_URL:http://dispatch:8080}") String dispatchBaseUrl) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.dispatchBaseUrl = dispatchBaseUrl;
        this.orderRepository = orderRepository;
        this.restaurantRepository = restaurantRepository;
        this.orderAuditRepository = orderAuditRepository;
        this.outboxRepository = outboxRepository;
        this.serviceTokenProvider = serviceTokenProvider;
        this.objectMapper = objectMapper;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(2000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public OrderService.OrderSummaryResponse transition(
            String orderId, String targetStatusRaw, String reason,
            String actorId, String actorRole, String requestId) {

        OrderStatus target;
        try {
            target = OrderStatus.valueOf(targetStatusRaw);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid status: " + targetStatusRaw);
        }

        boolean riderConfirmed = "RIDER".equals(actorRole) && confirmAssignedRider(orderId, target, actorId);
        return transactionTemplate.execute(status ->
                applyTransition(orderId, target, reason, actorId, actorRole, riderConfirmed, requestId));
    }

    private OrderService.OrderSummaryResponse applyTransition(
            String orderId, OrderStatus target, String reason,
            String actorId, String actorRole, boolean riderConfirmed, String requestId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

        OrderStatus current = order.getStatus();
        if (current == OrderStatus.DELIVERED || current == OrderStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order is already in terminal state " + current);
        }

        if (target == OrderStatus.CANCELLED) {
            handleCancel(order, current, reason, actorId, actorRole, requestId);
        } else {
            handleForwardTransition(order, current, target, reason, actorId, actorRole, riderConfirmed, requestId);
        }

        orderRepository.save(order);
        return new OrderService.OrderSummaryResponse(order.getId(), order.getStatus().name(), order.getTotal());
    }

    private void handleCancel(Order order, OrderStatus current, String reason,
                              String actorId, String actorRole, String requestId) {
        if (current == OrderStatus.PICKED_UP) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Orders in PICKED_UP state cannot be cancelled via the normal API");
        }
        boolean isOwnerCustomer = "CUSTOMER".equals(actorRole) && order.getCustomerId().equals(actorId);
        boolean isOwnerRestaurant = "RESTAURANT".equals(actorRole) && isRestaurantOwner(order.getRestaurantId(), actorId);
        boolean isAdmin = "ADMIN".equals(actorRole);

        boolean allowed = switch (current) {
            case PLACED -> isOwnerCustomer || isOwnerRestaurant || isAdmin;
            case ACCEPTED, READY -> isOwnerRestaurant || isAdmin;
            default -> false;
        };
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not authorized to cancel order in state " + current);
        }

        order.setStatus(OrderStatus.CANCELLED);
        String corrId = corr(requestId);
        orderAuditRepository.save(new OrderAudit(
                "audit_" + UUID.randomUUID(), order.getId(), actorId, current.name(), OrderStatus.CANCELLED.name(), reason));

        emitOutbox("order.cancelled", order.getId(), order.getVersion(), corrId, Map.of(
                "orderId", order.getId(),
                "status", OrderStatus.CANCELLED.name(),
                "orderVersion", order.getVersion(),
                "reason", reason != null ? reason : "Cancelled"
        ));

        if (order.getPaymentState() == PaymentState.PAID) {
            emitOutbox("order.refund.required", order.getId(), order.getVersion(), corrId, Map.of(
                    "orderId", order.getId(),
                    "providerEventId", "",
                    "reason", "ORDER_CANCELLED_AFTER_PAYMENT"
            ));
        }
    }

    private void handleForwardTransition(Order order, OrderStatus current, OrderStatus target,
                                         String reason, String actorId, String actorRole, boolean riderConfirmed,
                                         String requestId) {
        boolean isValidStep = switch (current) {
            case PLACED -> target == OrderStatus.ACCEPTED;
            case ACCEPTED -> target == OrderStatus.READY;
            case READY -> target == OrderStatus.PICKED_UP;
            case PICKED_UP -> target == OrderStatus.DELIVERED;
            default -> false;
        };
        if (!isValidStep) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid transition from " + current + " to " + target);
        }

        boolean isAdmin = "ADMIN".equals(actorRole);
        switch (target) {
            case ACCEPTED -> {
                if (!isAdmin && !("RESTAURANT".equals(actorRole) && isRestaurantOwner(order.getRestaurantId(), actorId))) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only owning restaurant or admin can accept");
                }
                if (order.getPaymentState() != PaymentState.PAID) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Order cannot be ACCEPTED before payment is verified");
                }
            }
            case READY -> {
                if (!isAdmin && !("RESTAURANT".equals(actorRole) && isRestaurantOwner(order.getRestaurantId(), actorId))) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only owning restaurant or admin can mark READY");
                }
            }
            case PICKED_UP, DELIVERED -> {
                if (!isAdmin) {
                    if (!"RIDER".equals(actorRole)) {
                        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only assigned rider or admin can transition to " + target);
                    }
                    if (!actorId.equals(order.getAssignedRiderId())) {
                        if (!riderConfirmed) {
                            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order changed during the request; try again");
                        }
                        order.setAssignedRiderId(actorId);
                    }
                }
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported target status");
        }

        order.setStatus(target);
        String corrId = corr(requestId);
        orderAuditRepository.save(new OrderAudit(
                "audit_" + UUID.randomUUID(), order.getId(), actorId, current.name(), target.name(), reason));

        switch (target) {
            case ACCEPTED -> emitOutbox("order.accepted", order.getId(), order.getVersion(), corrId, Map.of(
                    "orderId", order.getId(), "status", target.name(), "orderVersion", order.getVersion()));
            case READY -> emitOutbox("order.ready", order.getId(), order.getVersion(), corrId, Map.of(
                    "orderId", order.getId(),
                    "status", target.name(),
                    "orderVersion", order.getVersion(),
                    "pickup", Map.of("lat", order.getPickupLat(), "lng", order.getPickupLng()),
                    "dropoff", Map.of("lat", order.getDropoffLat(), "lng", order.getDropoffLng())));
            case PICKED_UP -> emitOutbox("order.picked_up", order.getId(), order.getVersion(), corrId, Map.of(
                    "orderId", order.getId(),
                    "status", target.name(),
                    "riderId", order.getAssignedRiderId() != null ? order.getAssignedRiderId() : actorId,
                    "orderVersion", order.getVersion()));
            case DELIVERED -> emitOutbox("order.delivered", order.getId(), order.getVersion(), corrId, Map.of(
                    "orderId", order.getId(),
                    "status", target.name(),
                    "riderId", order.getAssignedRiderId() != null ? order.getAssignedRiderId() : actorId,
                    "orderVersion", order.getVersion()));
            default -> {}
        }
    }

    /**
     * Checks the rider before the transaction, so a slow Dispatch never holds the order row lock. The answer stays
     * valid: an assignment only ends when the order is cancelled or delivered, which the transaction checks.
     */
    private boolean confirmAssignedRider(String orderId, OrderStatus target, String riderId) {
        OrderStatus required = switch (target) {
            case PICKED_UP -> OrderStatus.READY;
            case DELIVERED -> OrderStatus.PICKED_UP;
            default -> null;
        };
        // A projection, not the entity: a cached entity would hide newer changes from the locking read.
        OrderRepository.RiderCheck order = orderRepository.findRiderCheck(orderId).orElse(null);
        if (order == null || order.getStatus() != required) {
            return false; // The transaction reports the precise error
        }
        if (riderId.equals(order.getAssignedRiderId())) {
            return true;
        }
        try {
            String token = serviceTokenProvider.issueServiceToken("assignment:read");
            @SuppressWarnings("unchecked")
            Map<String, Object> resp = restClient.get()
                    .uri(dispatchBaseUrl + "/internal/orders/{id}/assignment", orderId)
                    .header("Authorization", "Bearer " + token)
                    .retrieve()
                    .body(Map.class);
            if (resp != null && riderId.equals(resp.get("rider_id"))) {
                return true;
            }
        } catch (HttpClientErrorException.NotFound e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No active rider assignment for this order");
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dispatch unavailable for assignment check");
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Rider is not assigned to this order");
    }

    private boolean isRestaurantOwner(String restaurantId, String actorId) {
        return restaurantRepository.findById(restaurantId)
                .map(r -> r.getOwnerIdentityId().equals(actorId))
                .orElse(false);
    }

    private void emitOutbox(String type, String orderId, long version, String corrId, Map<String, Object> data) {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> envelope = Map.of(
                "eventId", eventId.toString(),
                "type", type,
                "occurredAt", Instant.now().toString(),
                "correlationId", corrId,
                "aggregateId", orderId,
                "aggregateVersion", version,
                "schemaVersion", 1,
                "data", data
        );
        try {
            outboxRepository.save(new OutboxEvent(
                    eventId, type, orderId, version, type, objectMapper.writeValueAsString(envelope), corrId));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize outbox event " + type, e);
        }
    }

    private String corr(String requestId) {
        return requestId != null && !requestId.isBlank() ? requestId : "req_" + UUID.randomUUID();
    }
}
