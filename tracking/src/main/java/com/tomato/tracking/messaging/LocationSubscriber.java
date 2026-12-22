package com.tomato.tracking.messaging;

import com.tomato.tracking.application.EtaEstimator;
import com.tomato.tracking.application.SubscriptionRegistry;
import com.tomato.tracking.application.TrackingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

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

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String json = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode node = objectMapper.readTree(json);
            String riderId = node.path("riderId").asText("");
            double lat = node.path("lat").asDouble();
            double lng = node.path("lng").asDouble();
            String receivedAt = node.path("receivedAt").asText(Instant.now().toString());
            if (riderId.isBlank()) {
                return;
            }

            List<Map<String, Object>> orders = jdbc.queryForList("""
                    SELECT order_id, status, pickup_lat, pickup_lng, dropoff_lat, dropoff_lng
                    FROM tracking_order
                    WHERE rider_id = ? AND status NOT IN ('DELIVERED', 'CANCELLED')
                    """, riderId);
            for (Map<String, Object> row : orders) {
                String orderId = (String) row.get("order_id");
                String status = (String) row.get("status");
                Double dropLat = (Double) row.get("dropoff_lat");
                Double dropLng = (Double) row.get("dropoff_lng");
                Integer eta = etaEstimator.estimateMinutes(status, lat, lng,
                        (Double) row.get("pickup_lat"), (Double) row.get("pickup_lng"), dropLat, dropLng);

                TrackingService.TrackingSnapshot snapshot = new TrackingService.TrackingSnapshot(
                        orderId,
                        status,
                        new TrackingService.RiderLocation(lat, lng, receivedAt),
                        eta,
                        true,
                        false,
                        Instant.now().toString()
                );
                subscriptionRegistry.broadcastUpdate(orderId, snapshot);
            }
        } catch (Exception e) {
            log.debug("Failed to process loc:updates message: {}", e.getMessage());
        }
    }
}
