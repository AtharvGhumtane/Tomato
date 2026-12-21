package com.tomato.payment.messaging;

import com.tomato.payment.config.RabbitConfig;
import com.tomato.payment.domain.Payment;
import com.tomato.payment.domain.WebhookEvent;
import com.tomato.payment.persistence.PaymentRepository;
import com.tomato.payment.persistence.WebhookEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

@Component
public class PaymentResultConsumer {

    private static final Logger log = LoggerFactory.getLogger(PaymentResultConsumer.class);

    private final JdbcTemplate jdbcTemplate;
    private final WebhookEventRepository webhookEventRepository;
    private final PaymentRepository paymentRepository;
    private final ObjectMapper objectMapper;

    public PaymentResultConsumer(
            JdbcTemplate jdbcTemplate,
            WebhookEventRepository webhookEventRepository,
            PaymentRepository paymentRepository,
            ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.webhookEventRepository = webhookEventRepository;
        this.paymentRepository = paymentRepository;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = RabbitConfig.PAYMENT_QUEUE)
    @Transactional
    public void onEvent(String payload) {
        try {
            JsonNode root = objectMapper.readTree(payload);
            UUID eventId = UUID.fromString(root.path("eventId").asText());
            int inserted = jdbcTemplate.update(
                    "INSERT INTO inbox(consumer, event_id, received_at) VALUES ('payment.events', ?, clock_timestamp()) ON CONFLICT DO NOTHING",
                    eventId);
            if (inserted == 0) {
                return; // Duplicate event
            }

            String type = root.path("type").asText();
            JsonNode data = root.path("data");
            if ("order.payment.result".equals(type)) {
                String providerEventId = data.path("providerEventId").asText();
                String outcome = data.path("outcome").asText();
                applyOutcome(providerEventId, outcome);
            } else if ("order.refund.required".equals(type) || "order.cancelled".equals(type)) {
                String orderId = data.path("orderId").asText();
                flagRefundForOrder(orderId);
            }
        } catch (Exception e) {
            log.warn("Failed processing payment event: {}", e.getMessage());
            throw new IllegalStateException("Failed to process payment event", e);
        }
    }

    private void applyOutcome(String providerEventId, String outcome) {
        WebhookEvent.State state = switch (outcome) {
            case "PAID" -> WebhookEvent.State.SUCCEEDED;
            case "CANCELLED_REFUND_REQUIRED", "DUPLICATE_PAYMENT_REFUND_REQUIRED" -> WebhookEvent.State.CANCELLED_REFUND_REQUIRED;
            case "AMOUNT_MISMATCH" -> WebhookEvent.State.AMOUNT_MISMATCH;
            default -> WebhookEvent.State.PENDING_APPLY;
        };
        webhookEventRepository.findById(providerEventId).ifPresent(we -> {
            we.setState(state);
            webhookEventRepository.save(we);
        });
        paymentRepository.findByProviderEventId(providerEventId).ifPresent(p -> {
            p.setState(state);
            if (state == WebhookEvent.State.CANCELLED_REFUND_REQUIRED) {
                p.flagManualRefund();
            }
            paymentRepository.save(p);
        });
    }

    private void flagRefundForOrder(String orderId) {
        List<Payment> payments = paymentRepository.findByOrderId(orderId);
        for (Payment p : payments) {
            if (p.getState() == WebhookEvent.State.SUCCEEDED) {
                p.flagManualRefund();
                paymentRepository.save(p);
            }
        }
    }
}
