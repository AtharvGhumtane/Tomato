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

            // Consumers run in parallel, so every branch must work whether or not the row exists yet.
            if (type.startsWith("order.")) {
                String status = data.path("status").asText();
                String customerId = data.hasNonNull("customerId") ? data.path("customerId").asText() : null;
                String riderId = data.hasNonNull("riderId") ? data.path("riderId").asText() : null;
                JsonNode pickup = data.path("pickup");
                JsonNode dropoff = data.path("dropoff");
                if (orderId.isBlank() || status.isBlank()) {
                    throw new IllegalArgumentException("Order event is missing orderId or status");
                }
                jdbc.update("""
                        INSERT INTO tracking_order(order_id, customer_id, status, order_version, rider_id,
                                                   pickup_lat, pickup_lng, dropoff_lat, dropoff_lng, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, clock_timestamp())
                        ON CONFLICT (order_id) DO UPDATE SET
                            customer_id = COALESCE(tracking_order.customer_id, EXCLUDED.customer_id),
                            pickup_lat = COALESCE(tracking_order.pickup_lat, EXCLUDED.pickup_lat),
                            pickup_lng = COALESCE(tracking_order.pickup_lng, EXCLUDED.pickup_lng),
                            dropoff_lat = COALESCE(tracking_order.dropoff_lat, EXCLUDED.dropoff_lat),
                            dropoff_lng = COALESCE(tracking_order.dropoff_lng, EXCLUDED.dropoff_lng),
                            rider_id = COALESCE(EXCLUDED.rider_id, tracking_order.rider_id),
                            status = CASE WHEN EXCLUDED.order_version > tracking_order.order_version
                                          THEN EXCLUDED.status ELSE tracking_order.status END,
                            order_version = GREATEST(tracking_order.order_version, EXCLUDED.order_version),
                            updated_at = clock_timestamp()
                        """, orderId, customerId, status, orderVersion, riderId,
                        coordinate(pickup, "lat"), coordinate(pickup, "lng"),
                        coordinate(dropoff, "lat"), coordinate(dropoff, "lng"));
            } else if ("dispatch.rider.assigned".equals(type)) {
                // Riders are only assigned to READY orders; version 0 lets any order event replace this status.
                jdbc.update("""
                        INSERT INTO tracking_order(order_id, status, order_version, rider_id, assignment_version, updated_at)
                        VALUES (?, 'READY', 0, ?, 1, clock_timestamp())
                        ON CONFLICT (order_id) DO UPDATE SET
                            rider_id = EXCLUDED.rider_id,
                            assignment_version = tracking_order.assignment_version + 1,
                            updated_at = clock_timestamp()
                        """, orderId, data.path("riderId").asText());
            } else if ("dispatch.cancelled".equals(type)) {
                // Dispatch cancels only after the order itself was cancelled.
                jdbc.update("""
                        INSERT INTO tracking_order(order_id, status, order_version, assignment_version, updated_at)
                        VALUES (?, 'CANCELLED', 0, 1, clock_timestamp())
                        ON CONFLICT (order_id) DO UPDATE SET
                            rider_id = NULL,
                            assignment_version = tracking_order.assignment_version + 1,
                            updated_at = clock_timestamp()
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

    private static Double coordinate(JsonNode point, String axis) {
        return point.hasNonNull(axis) ? point.path(axis).asDouble() : null;
    }
}
