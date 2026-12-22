package com.tomato.aisupport.application;

import org.springframework.ai.tool.annotation.Tool;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-request authorized Spring AI tools. Binds the caller's orderId and JWT server-side
 * and enforces a strict maximum of 4 tool calls per support request.
 */
public class OrderSupportTools {

    private static final int MAX_TOOL_CALLS = 4;

    private final String authorizedOrderId;
    private final String userAuthHeader;
    private final BackendDataClient backendClient;
    private final DelayClassifier delayClassifier;
    private final AtomicInteger calls = new AtomicInteger(0);
    private final Set<String> usedSources = Collections.synchronizedSet(new LinkedHashSet<>());

    private Map<String, Object> cachedOrder;
    private Map<String, Object> cachedTracking;
    private boolean trackingFetched;

    public OrderSupportTools(
            String authorizedOrderId,
            String userAuthHeader,
            BackendDataClient backendClient,
            DelayClassifier delayClassifier,
            Map<String, Object> preloadedOrder) {
        this.authorizedOrderId = authorizedOrderId;
        this.userAuthHeader = userAuthHeader;
        this.backendClient = backendClient;
        this.delayClassifier = delayClassifier;
        this.cachedOrder = preloadedOrder;
        if (preloadedOrder != null) {
            usedSources.add("order");
        }
    }

    @Tool(description = "Get authorized order status, total, restaurantId, and updatedAt for the order.")
    public Map<String, Object> getOrderDetails(String orderId) {
        if (!checkAccessAndQuota(orderId)) {
            return Map.of("available", false, "reason", "Access denied or tool call limit exceeded");
        }
        if (cachedOrder == null) {
            cachedOrder = backendClient.fetchOrderContext(authorizedOrderId, userAuthHeader);
        }
        if (cachedOrder == null) {
            return Map.of("available", false, "reason", "Order unavailable");
        }
        usedSources.add("order");
        return Map.of(
                "orderId", authorizedOrderId,
                "status", String.valueOf(cachedOrder.get("status")),
                "total", cachedOrder.get("total"),
                "restaurantId", String.valueOf(cachedOrder.get("restaurant_id")),
                "updatedAt", String.valueOf(cachedOrder.getOrDefault("updated_at", Instant.now().toString()))
        );
    }

    @Tool(description = "Get the rider's latest GPS location (lat, lng, receivedAt, stale) for the order.")
    public Map<String, Object> getRiderLocation(String orderId) {
        if (!checkAccessAndQuota(orderId)) {
            return Map.of("available", false, "reason", "Access denied or tool call limit exceeded");
        }
        Map<String, Object> tr = getTracking();
        if (tr == null) {
            return Map.of("available", false, "reason", "Tracking unavailable");
        }
        usedSources.add("tracking");
        Object loc = tr.get("rider_location");
        if (loc == null) {
            return Map.of("available", false, "stale", Boolean.TRUE.equals(tr.get("stale")));
        }
        return Map.of("available", true, "riderLocation", loc, "stale", Boolean.TRUE.equals(tr.get("stale")));
    }

    @Tool(description = "Get the estimated ETA in minutes for the order, if fresh location is available.")
    public Map<String, Object> getOrderETA(String orderId) {
        if (!checkAccessAndQuota(orderId)) {
            return Map.of("available", false, "reason", "Access denied or tool call limit exceeded");
        }
        Map<String, Object> tr = getTracking();
        if (tr == null || tr.get("eta_minutes") == null) {
            return Map.of("available", false);
        }
        usedSources.add("tracking");
        return Map.of(
                "available", true,
                "etaMinutes", tr.get("eta_minutes"),
                "estimated", true,
                "asOf", String.valueOf(tr.get("as_of"))
        );
    }

    @Tool(description = "Deterministically classify the current delay or status stage for the order.")
    public Map<String, Object> classifyDelayReason(String orderId) {
        if (!checkAccessAndQuota(orderId)) {
            return Map.of("available", false, "reason", "Access denied or tool call limit exceeded");
        }
        Map<String, Object> tr = getTracking();
        if (tr != null) {
            usedSources.add("tracking");
        }
        usedSources.add("order");
        return delayClassifier.classify(cachedOrder, tr);
    }

    public List<String> getUsedSources() {
        return List.copyOf(usedSources);
    }

    public synchronized Map<String, Object> getTracking() {
        if (!trackingFetched) {
            trackingFetched = true; // During an outage, do not wait for the timeout again on every tool call
            cachedTracking = backendClient.fetchTracking(authorizedOrderId, userAuthHeader);
        }
        return cachedTracking;
    }

    private boolean checkAccessAndQuota(String requestedOrderId) {
        if (calls.incrementAndGet() > MAX_TOOL_CALLS) {
            return false;
        }
        return authorizedOrderId.equals(requestedOrderId);
    }
}
