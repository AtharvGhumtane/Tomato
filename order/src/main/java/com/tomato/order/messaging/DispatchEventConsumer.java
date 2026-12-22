package com.tomato.order.messaging;

import com.tomato.order.config.RabbitConfig;
import com.tomato.order.application.PaymentApplyService;
import com.tomato.order.domain.OrderStatus;
import com.tomato.order.persistence.OrderRepository;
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
public class DispatchEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(DispatchEventConsumer.class);

    private final JdbcTemplate jdbc;
    private final OrderRepository orderRepository;
    private final PaymentApplyService paymentApplyService;
    private final ObjectMapper objectMapper;

    public DispatchEventConsumer(
            JdbcTemplate jdbc,
            OrderRepository orderRepository,
            PaymentApplyService paymentApplyService,
            ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.orderRepository = orderRepository;
        this.paymentApplyService = paymentApplyService;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = RabbitConfig.ORDER_QUEUE)
    @Transactional
    public void onEvent(String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            UUID eventId = UUID.fromString(root.path("eventId").asText());
            int inserted = jdbc.update(
                    "INSERT INTO inbox(consumer, event_id, received_at) VALUES ('order.events', ?, clock_timestamp()) ON CONFLICT DO NOTHING",
                    eventId);
            if (inserted == 0) {
                return;
            }
            String type = root.path("type").asText();
            JsonNode data = root.path("data");
            String orderId = data.path("orderId").asText();

            if ("payment.apply.requested".equals(type)) {
                String providerEventId = data.path("providerEventId").asText();
                long amount;
                try {
                    amount = data.path("amount").bigIntegerValue().longValueExact();
                } catch (ArithmeticException e) {
                    throw new IllegalArgumentException("Invalid payment amount in event", e);
                }
                if (providerEventId.isBlank() || orderId.isBlank()
                        || !data.path("amount").isIntegralNumber() || amount < 0) {
                    throw new IllegalArgumentException("Invalid payment application event");
                }
                paymentApplyService.apply(providerEventId, orderId, amount, root.path("correlationId").asText());
            } else if ("dispatch.rider.assigned".equals(type)) {
                String riderId = data.path("riderId").asText();
                orderRepository.findByIdForUpdate(orderId).ifPresent(order -> {
                    if (order.getStatus() != OrderStatus.CANCELLED) {
                        order.setAssignedRiderId(riderId);
                        orderRepository.save(order);
                    }
                });
            } else if ("dispatch.cancelled".equals(type)) {
                orderRepository.findByIdForUpdate(orderId).ifPresent(order -> {
                    order.setAssignedRiderId(null);
                    orderRepository.save(order);
                });
            }
        } catch (Exception e) {
            log.warn("Failed processing order.q event: {}", e.getMessage());
            throw new IllegalStateException("Order event consumer failed", e);
        }
    }
}
