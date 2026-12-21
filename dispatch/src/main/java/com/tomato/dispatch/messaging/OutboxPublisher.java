package com.tomato.dispatch.messaging;

import com.tomato.dispatch.config.RabbitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbitTemplate;

    public OutboxPublisher(JdbcTemplate jdbc, RabbitTemplate rabbitTemplate) {
        this.jdbc = jdbc;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Scheduled(fixedDelayString = "${OUTBOX_POLL_MS:1000}")
    @Transactional
    public void publishPending() {
        List<Map<String, Object>> due = jdbc.queryForList("""
                SELECT id, routing_key, payload::text AS payload, attempts
                FROM outbox
                WHERE published_at IS NULL AND next_attempt_at <= clock_timestamp()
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
                rabbitTemplate.convertAndSend(RabbitConfig.EVENTS_EXCHANGE, routingKey, payload, msg -> {
                    msg.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                    msg.getMessageProperties().setMessageId(id.toString());
                    msg.getMessageProperties().setContentType("application/json");
                    return msg;
                });
                jdbc.update("UPDATE outbox SET published_at = clock_timestamp() WHERE id = ?", id);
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
}
