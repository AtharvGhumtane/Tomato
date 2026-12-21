package com.tomato.dispatch.messaging;

import com.tomato.dispatch.application.DispatchService;
import com.tomato.dispatch.config.RabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Component
public class OrderEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(OrderEventConsumer.class);

    private final DispatchService dispatchService;
    private final ObjectMapper objectMapper;

    public OrderEventConsumer(DispatchService dispatchService, ObjectMapper objectMapper) {
        this.dispatchService = dispatchService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = RabbitConfig.DISPATCH_QUEUE)
    public void onOrderEvent(String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            UUID eventId = UUID.fromString(root.path("eventId").asText());
            String type = root.path("type").asText();
            JsonNode data = root.path("data");
            String orderId = data.path("orderId").asText();
            long version = data.path("orderVersion").asLong(0L);

            switch (type) {
                case "order.ready" -> {
                    double pickupLat = data.path("pickup").path("lat").asDouble();
                    double pickupLng = data.path("pickup").path("lng").asDouble();
                    boolean shouldSearch = dispatchService.recordOrderReady(eventId, orderId, version, pickupLat, pickupLng);
                    if (shouldSearch) {
                        // Immediate first search right after committing dispatch_job
                        dispatchService.tryCreateOffer(orderId);
                    }
                }
                case "order.cancelled" -> {
                    String reason = data.path("reason").asText("CANCELLED");
                    dispatchService.handleOrderCancelled(eventId, orderId, version, reason);
                }
                case "order.delivered" -> dispatchService.handleOrderDelivered(eventId, orderId, version);
                default -> log.debug("Ignoring unhandled event type {} on dispatch.q", type);
            }
        } catch (Exception e) {
            log.warn("Failed processing dispatch event: {}", e.getMessage());
            throw new IllegalStateException("Dispatch event processing failed", e);
        }
    }
}
