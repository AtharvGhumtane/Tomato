package com.tomato.aisupport.application;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;

@Component
public class DelayClassifier {

    public Map<String, Object> classify(Map<String, Object> orderCtx, Map<String, Object> tracking) {
        String asOf = tracking != null && tracking.get("as_of") != null
                ? String.valueOf(tracking.get("as_of"))
                : Instant.now().toString();

        if (orderCtx == null) {
            return Map.of("category", "UNKNOWN", "evidence", "Order details unavailable", "asOf", asOf);
        }

        String status = String.valueOf(orderCtx.get("status"));
        boolean stale = tracking != null && Boolean.TRUE.equals(tracking.get("stale"));
        Object riderLocation = tracking != null ? tracking.get("rider_location") : null;

        return switch (status) {
            case "PLACED", "ACCEPTED" -> Map.of(
                    "category", "AWAITING_RESTAURANT",
                    "evidence", "Order status is " + status + " at restaurant " + orderCtx.get("restaurant_id"),
                    "asOf", asOf);
            case "READY" -> Map.of(
                    "category", "AWAITING_RIDER",
                    "evidence", "Order is READY and awaiting rider pickup",
                    "asOf", asOf);
            case "PICKED_UP" -> {
                if (stale || riderLocation == null) {
                    yield Map.of(
                            "category", "LOCATION_STALE",
                            "evidence", "Order is PICKED_UP but rider GPS location is stale or unavailable",
                            "asOf", asOf);
                }
                yield Map.of(
                        "category", "IN_TRANSIT",
                        "evidence", "Rider is in transit with fresh GPS location",
                        "asOf", asOf);
            }
            case "DELIVERED", "CANCELLED" -> Map.of(
                    "category", "NONE",
                    "evidence", "Order is already in terminal state " + status,
                    "asOf", asOf);
            default -> Map.of(
                    "category", "UNKNOWN",
                    "evidence", "Unrecognized order status " + status,
                    "asOf", asOf);
        };
    }
}
