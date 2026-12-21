package com.tomato.tracking.messaging;

import com.tomato.tracking.application.SubscriptionRegistry;
import com.tomato.tracking.application.TrackingService;
import com.tomato.tracking.config.RabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Component
public class TrackingEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(TrackingEventConsumer.class);

    private final JdbcTemplate jdbc;
    private final TrackingService trackingService;
    private final SubscriptionRegistry subscriptionRegistry;
    private final ObjectMapper objectMapper;

    public TrackingEventConsumer(
            JdbcTemplate jdbc,
            TrackingService trackingService,
            SubscriptionRegistry subscriptionRegistry,
            ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.trackingService = trackingService;
        this.subscriptionRegistry = subscriptionRegistry;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = RabbitConfig.TRACKING_QUEUE)
    @Transactional
    public void onEvent(String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            UUID eventId = UUID.fromString(root.path("eventId").asText());
            int inserted = jdbc.update(
                    "INSERT INTO inbox(consumer, event_id, received_at) VALUES ('tracking.events', ?, clock_timestamp()) ON CONFLICT DO NOTHING",
                    eventId);
            if (inserted == 0) {
                return;
            }

            String type = root.path("type").asText();
            JsonNode data = root.path("data");
            String orderId = data.path("orderId").asText();
            long orderVersion = data.path("orderVersion").asLong(0L);

            if ("order.created".equals(type)) {
                String customerId = data.path("customerId").asText("");
                double dropLat = data.path("dropoff").path("lat").asDouble(0.0);
                double dropLng = data.path("dropoff").path("lng").asDouble(0.0);
                jdbc.update("""
                        INSERT INTO tracking_order(order_id, customer_id, status, order_version, dropoff_lat, dropoff_lng, updated_at)
                        VALUES (?, ?, 'PLACED', ?, ?, ?, clock_timestamp())
                        ON CONFLICT (order_id) DO NOTHING
                        """, orderId, customerId, orderVersion, dropLat, dropLng);
            } else if (type.startsWith("order.")) {
                String newStatus = data.path("status").asText();
                String riderId = data.has("riderId") ? data.path("riderId").asText(null) : null;
                jdbc.update("""
                        UPDATE tracking_order
                        SET status = ?,
                            order_version = ?,
                            rider_id = COALESCE(?, rider_id),
                            updated_at = clock_timestamp()
                        WHERE order_id = ? AND order_version < ?
                        """, newStatus, orderVersion, riderId, orderId, orderVersion);
            } else if ("dispatch.rider.assigned".equals(type)) {
                String riderId = data.path("riderId").asText();
                jdbc.update("""
                        UPDATE tracking_order
                        SET rider_id = ?, assignment_version = assignment_version + 1, updated_at = clock_timestamp()
                        WHERE order_id = ?
                        """, riderId, orderId);
            } else if ("dispatch.cancelled".equals(type)) {
                jdbc.update("""
                        UPDATE tracking_order
                        SET rider_id = NULL, assignment_version = assignment_version + 1, updated_at = clock_timestamp()
                        WHERE order_id = ?
                        """, orderId);
            }

            jdbc.update("""
                    INSERT INTO tracking_event(id, order_id, kind, payload, created_at)
                    VALUES (?, ?, ?, ?::jsonb, clock_timestamp())
                    """, "tevt_" + UUID.randomUUID(), orderId, type, data.toString());

            TrackingService.TrackingSnapshot snapshot = trackingService.buildSnapshotFromProjection(orderId);
            if (snapshot != null) {
                subscriptionRegistry.broadcastUpdate(orderId, snapshot);
            }
        } catch (Exception e) {
            log.warn("Failed processing tracking event: {}", e.getMessage());
            throw new IllegalStateException("Tracking consumer failed", e);
        }
    }
}
