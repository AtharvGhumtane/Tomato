package com.tomato.payment.messaging;

import com.tomato.payment.config.RabbitConfig;
import com.tomato.payment.domain.OutboxEvent;
import com.tomato.payment.persistence.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class OutboxPublisher {

    private static final int MAX_PUBLISH_ATTEMPTS = 5;
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;

    public OutboxPublisher(OutboxRepository outboxRepository, RabbitTemplate rabbitTemplate) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Scheduled(fixedDelayString = "${OUTBOX_POLL_MS:1000}")
    @Transactional
    public void publishPending() {
        List<OutboxEvent> due = outboxRepository.findDueForPublish();
        for (OutboxEvent event : due) {
            try {
                boolean deadLetter = event.getAttempts() >= MAX_PUBLISH_ATTEMPTS;
                String exchange = deadLetter ? RabbitConfig.DLX_EXCHANGE : RabbitConfig.EVENTS_EXCHANGE;
                String routingKey = deadLetter ? "payment" : event.getRoutingKey();
                publishAndConfirm(exchange, routingKey, event.getPayload(), event.getId().toString());
                if (deadLetter) {
                    event.markDeadLettered();
                    log.error("Outbox event {} moved to payment.dlq after {} failed attempts",
                            event.getId(), event.getAttempts());
                } else {
                    event.markPublished();
                }
                outboxRepository.save(event);
            } catch (Exception e) {
                long backoffSeconds = Math.min(300L, 1L << Math.min(event.getAttempts(), 8));
                event.markFailed(e.getMessage(), Instant.now().plusSeconds(backoffSeconds));
                outboxRepository.save(event);
                log.warn("Outbox publish failed for event {} ({}): {}", event.getId(), event.getRoutingKey(), e.getMessage());
            }
        }
    }

    private void publishAndConfirm(String exchange, String routingKey, String payload, String eventId) throws Exception {
        CorrelationData correlationData = new CorrelationData(eventId);
        rabbitTemplate.convertAndSend(exchange, routingKey, payload, message -> {
            message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            message.getMessageProperties().setMessageId(eventId);
            message.getMessageProperties().setContentType("application/json");
            return message;
        }, correlationData);

        CorrelationData.Confirm confirm = correlationData.getFuture()
                .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!confirm.ack()) {
            throw new IllegalStateException("RabbitMQ rejected publish: " + confirm.reason());
        }
        if (correlationData.getReturned() != null) {
            throw new IllegalStateException("RabbitMQ returned unroutable message");
        }
    }
}
