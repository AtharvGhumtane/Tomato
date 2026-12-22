package com.tomato.tracking.messaging;

import com.tomato.tracking.application.EtaEstimator;
import com.tomato.tracking.application.SubscriptionRegistry;
import com.tomato.tracking.application.TrackingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.jdbc.core.ColumnMapRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Turns rider locations into SSE updates. Locations are collected and handled together a few times per second,
 * so the database cost is one query per flush, however many riders are moving, and none when nobody is watching.
 */
@Component
public class LocationSubscriber implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(LocationSubscriber.class);

    private final JdbcTemplate jdbc;
    private final EtaEstimator etaEstimator;
    private final SubscriptionRegistry subscriptionRegistry;
    private final ObjectMapper objectMapper;

    public LocationSubscriber(
            JdbcTemplate jdbc,
            EtaEstimator etaEstimator,
            SubscriptionRegistry subscriptionRegistry,
            ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.etaEstimator = etaEstimator;
        this.subscriptionRegistry = subscriptionRegistry;
        this.objectMapper = objectMapper;
    }

    private record Location(double lat, double lng, String receivedAt) {}

    private final Map<String, Location> latestByRider = new ConcurrentHashMap<>();

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (!subscriptionRegistry.hasSubscribers()) {
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
            String riderId = node.path("riderId").asText("");
            if (!riderId.isBlank()) {
                latestByRider.put(riderId, new Location(node.path("lat").asDouble(), node.path("lng").asDouble(),
                        node.path("receivedAt").asText(Instant.now().toString())));
            }
        } catch (Exception e) {
            log.debug("Ignoring malformed loc:updates message: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${LOCATION_FLUSH_MS:250}")
    public void flush() {
        Map<String, Location> locations = new HashMap<>();
        for (String riderId : latestByRider.keySet()) {
            Location location = latestByRider.remove(riderId);
            if (location != null) {
                locations.put(riderId, location);
            }
        }
        Set<String> watched = subscriptionRegistry.getActiveOrderIds();
        if (locations.isEmpty() || watched.isEmpty()) {
            return;
        }
        try {
            jdbc.query(con -> {
                var ps = con.prepareStatement("""
                        SELECT order_id, rider_id, status, pickup_lat, pickup_lng, dropoff_lat, dropoff_lng
                        FROM tracking_order
                        WHERE order_id = ANY (?) AND rider_id = ANY (?) AND status NOT IN ('DELIVERED', 'CANCELLED')
                        """);
                ps.setArray(1, con.createArrayOf("text", watched.toArray(String[]::new)));
                ps.setArray(2, con.createArrayOf("text", locations.keySet().toArray(String[]::new)));
                return ps;
            }, new ColumnMapRowMapper()).forEach(row -> broadcast(row, locations.get((String) row.get("rider_id"))));
        } catch (Exception e) {
            log.warn("Could not send {} location updates: {}", locations.size(), e.getMessage()); // The next ping retries
        }
    }

    private void broadcast(Map<String, Object> row, Location location) {
        String orderId = (String) row.get("order_id");
        String status = (String) row.get("status");
        Integer eta = etaEstimator.estimateMinutes(status, location.lat(), location.lng(),
                (Double) row.get("pickup_lat"), (Double) row.get("pickup_lng"),
                (Double) row.get("dropoff_lat"), (Double) row.get("dropoff_lng"));
        subscriptionRegistry.broadcastUpdate(orderId, new TrackingService.TrackingSnapshot(
                orderId,
                status,
                new TrackingService.RiderLocation(location.lat(), location.lng(), location.receivedAt()),
                eta,
                true,
                false,
                Instant.now().toString()));
    }
}
