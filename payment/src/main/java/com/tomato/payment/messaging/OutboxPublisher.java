package com.tomato.payment.messaging;

import com.tomato.payment.config.RabbitConfig;
import com.tomato.payment.domain.OutboxEvent;
import com.tomato.payment.persistence.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
public class OutboxPublisher {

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
                rabbitTemplate.convertAndSend(
                        RabbitConfig.EVENTS_EXCHANGE,
                        event.getRoutingKey(),
                        event.getPayload(),
                        message -> {
                            message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                            message.getMessageProperties().setMessageId(event.getId().toString());
                            message.getMessageProperties().setContentType("application/json");
                            return message;
                        });
                event.markPublished();
                outboxRepository.save(event);
            } catch (Exception e) {
                long backoffSeconds = Math.min(300L, 1L << Math.min(event.getAttempts(), 8));
                event.markFailed(e.getMessage(), Instant.now().plusSeconds(backoffSeconds));
                outboxRepository.save(event);
                log.warn("Outbox publish failed for event {} ({}): {}", event.getId(), event.getRoutingKey(), e.getMessage());
            }
        }
    }
}
