package com.tomato.aisupport.application;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Deterministic delay classification from verified order data. An order counts as delayed when it has been in
 * its current stage longer than that stage normally takes.
 */
@Component
public class DelayClassifier {

    private record Stage(String category, String description, Integer expectedMinutes) {}

    public Map<String, Object> classify(Map<String, Object> orderCtx, Map<String, Object> tracking) {
        return classify(orderCtx, tracking, Instant.now());
    }

    public Map<String, Object> classify(Map<String, Object> orderCtx, Map<String, Object> tracking, Instant now) {
        Map<String, Object> result = new LinkedHashMap<>();
        Stage stage = stageOf(orderCtx, tracking);
        Long minutes = orderCtx == null ? null : minutesSince(orderCtx.get("status_since"), now);

        StringBuilder evidence = new StringBuilder(stage.description());
        result.put("category", stage.category());
        if (stage.expectedMinutes() != null && minutes != null) {
            boolean delayed = minutes > stage.expectedMinutes();
            result.put("delayed", delayed);
            result.put("minutesInStatus", minutes);
            result.put("expectedMinutes", stage.expectedMinutes());
            evidence.append("; ").append(orderCtx.get("status")).append(" for ").append(minutes)
                    .append(" minutes, ").append(delayed ? "longer than" : "within")
                    .append(" the expected ").append(stage.expectedMinutes()).append(" minutes");
        }
        result.put("evidence", evidence.toString());
        result.put("asOf", tracking != null && tracking.get("as_of") != null
                ? String.valueOf(tracking.get("as_of")) : now.toString());
        return result;
    }

    private Stage stageOf(Map<String, Object> order, Map<String, Object> tracking) {
        if (order == null) {
            return new Stage("UNKNOWN", "Order details unavailable", null);
        }
        String status = String.valueOf(order.get("status"));
        boolean hasLocation = tracking != null && tracking.get("rider_location") != null
                && !Boolean.TRUE.equals(tracking.get("stale"));
        Object riderId = order.get("assigned_rider_id");
        boolean riderAssigned = hasLocation || (riderId != null && !String.valueOf(riderId).isBlank());

        return switch (status) {
            case "PLACED" -> "UNPAID".equals(order.get("payment_state"))
                    ? new Stage("AWAITING_PAYMENT", "Payment has not been confirmed yet", 5)
                    : new Stage("AWAITING_RESTAURANT", "Waiting for the restaurant to accept the order", 5);
            case "ACCEPTED" -> new Stage("AWAITING_RESTAURANT", "The restaurant is preparing the order", 20);
            case "READY" -> riderAssigned
                    ? new Stage("RIDER_TO_RESTAURANT", "Food is ready and the assigned rider is on the way to collect it", 15)
                    : new Stage("AWAITING_RIDER", "Food is ready and awaiting rider pickup; no rider has accepted yet", 3);
            case "PICKED_UP" -> hasLocation
                    ? new Stage("IN_TRANSIT", "The rider has the order and is on the way", 30)
                    : new Stage("LOCATION_STALE", "The rider has the order but their GPS location is stale or unavailable", 30);
            case "DELIVERED", "CANCELLED" -> new Stage("NONE", "Order is already in terminal state " + status, null);
            default -> new Stage("UNKNOWN", "Unrecognized order status " + status, null);
        };
    }

    private static Long minutesSince(Object since, Instant now) {
        try {
            return Math.max(0, Duration.between(Instant.parse(String.valueOf(since)), now).toMinutes());
        } catch (Exception e) {
            return null; // Unknown start time: make no claim about lateness
        }
    }
}
