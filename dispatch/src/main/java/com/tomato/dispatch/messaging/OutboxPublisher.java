package com.tomato.dispatch.messaging;

import com.tomato.dispatch.config.RabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class OutboxPublisher {

    /** Informational events that no service consumes yet; having no bound queue is normal for these. */
    private static final Set<String> CONSUMER_OPTIONAL = Set.of(
            "dispatch.offer.created", "dispatch.offer.expired", "dispatch.rider.released");
    private static final int MAX_PUBLISH_ATTEMPTS = 5;
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbitTemplate;

    public OutboxPublisher(JdbcTemplate jdbc, RabbitTemplate rabbitTemplate) {
        this.jdbc = jdbc;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Scheduled(fixedDelayString = "${OUTBOX_POLL_MS:250}")
    @Transactional
    public void publishPending() {
        List<Map<String, Object>> due = jdbc.queryForList("""
                SELECT id, routing_key, payload::text AS payload, attempts
                FROM outbox
                WHERE published_at IS NULL AND dead_lettered_at IS NULL AND next_attempt_at <= clock_timestamp()
                ORDER BY created_at ASC
                LIMIT 25
                FOR UPDATE SKIP LOCKED
                """);
        for (Map<String, Object> row : due) {
            UUID id = (UUID) row.get("id");
            String routingKey = (String) row.get("routing_key");
            String payload = (String) row.get("payload");
            int attempts = ((Number) row.get("attempts")).intValue();
            try {
                boolean deadLetter = attempts >= MAX_PUBLISH_ATTEMPTS;
                String exchange = deadLetter ? RabbitConfig.DLX_EXCHANGE : RabbitConfig.EVENTS_EXCHANGE;
                String targetRoutingKey = deadLetter ? "dispatch" : routingKey;
                publishAndConfirm(exchange, targetRoutingKey, payload, id.toString());
                if (deadLetter) {
                    jdbc.update("UPDATE outbox SET dead_lettered_at = clock_timestamp() WHERE id = ?", id);
                    log.error("Outbox event {} moved to dispatch.dlq after {} failed attempts", id, attempts);
                } else {
                    jdbc.update("UPDATE outbox SET published_at = clock_timestamp() WHERE id = ?", id);
                }
            } catch (Exception e) {
                long backoffSec = Math.min(300L, 1L << Math.min(attempts, 8));
                jdbc.update("""
                        UPDATE outbox
                        SET attempts = attempts + 1,
                            last_error = ?,
                            next_attempt_at = clock_timestamp() + (? || ' seconds')::interval
                        WHERE id = ?
                        """, e.getMessage(), String.valueOf(backoffSec), id);
                log.warn("Dispatch outbox publish failed for {} ({}): {}", id, routingKey, e.getMessage());
            }
        }

    }

    private void publishAndConfirm(String exchange, String routingKey, String payload, String eventId) throws Exception {
        CorrelationData correlationData = new CorrelationData(eventId);
        rabbitTemplate.convertAndSend(exchange, routingKey, payload, msg -> {
            msg.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            msg.getMessageProperties().setMessageId(eventId);
            msg.getMessageProperties().setContentType("application/json");
            return msg;
        }, correlationData);

        CorrelationData.Confirm confirm = correlationData.getFuture()
                .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!confirm.ack()) {
            throw new IllegalStateException("RabbitMQ rejected publish: " + confirm.reason());
        }
        if (correlationData.getReturned() != null && !CONSUMER_OPTIONAL.contains(routingKey)) {
            throw new IllegalStateException("RabbitMQ returned unroutable message");
        }
    }
}
