package com.tomato.tracking.messaging;

import org.aopalliance.intercept.MethodInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.ContainerCustomizer;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Bounded retry for failed deliveries: 5s, 30s, 5m, then the dead-letter queue. Failures that can never
 * succeed (malformed payload, unknown order) skip the retries. The original is acknowledged only after the
 * broker confirms the copy, so a message can be duplicated (inbox dedupes it) but not lost.
 */
@Configuration
public class FailedMessageRouting {

    static final String ATTEMPT_HEADER = "x-attempt";
    private static final String KEY = "tracking";
    private static final String RETRY_RETURN_EXCHANGE = "tomato.retry.return";
    private static final String DLX = "tomato.dlx";
    private static final List<String> RETRY_QUEUES = List.of(KEY + ".retry.5s", KEY + ".retry.30s", KEY + ".retry.5m");
    private static final List<Integer> RETRY_TTLS_MS = List.of(5_000, 30_000, 300_000);
    private static final Logger log = LoggerFactory.getLogger(FailedMessageRouting.class);

    @Bean
    public Declarables retryQueues() {
        Declarables declarables = new Declarables();
        for (int i = 0; i < RETRY_QUEUES.size(); i++) {
            declarables.getDeclarables().add(QueueBuilder.durable(RETRY_QUEUES.get(i))
                    .ttl(RETRY_TTLS_MS.get(i))
                    .deadLetterExchange(RETRY_RETURN_EXCHANGE)
                    .deadLetterRoutingKey(KEY)
                    .build());
        }
        return declarables;
    }

    @Bean
    public ContainerCustomizer<SimpleMessageListenerContainer> failedMessageCustomizer(RabbitTemplate rabbitTemplate) {
        MethodInterceptor routeFailures = invocation -> {
            try {
                return invocation.proceed();
            } catch (Exception failure) {
                if (!(invocation.getArguments()[1] instanceof Message message)) {
                    throw failure;
                }
                try {
                    route(rabbitTemplate, message, failure);
                    return null; // Safely handed over: acknowledge the original
                } catch (Exception routingFailure) {
                    log.error("Could not reroute failed message; it will be redelivered: {}", routingFailure.getMessage());
                    TimeUnit.SECONDS.sleep(1); // Avoid a hot redelivery loop while the broker is unhealthy
                    throw failure;
                }
            }
        };
        return container -> container.setAdviceChain(routeFailures);
    }

    private static void route(RabbitTemplate rabbitTemplate, Message message, Exception failure) throws Exception {
        Object header = message.getMessageProperties().getHeader(ATTEMPT_HEADER);
        int attempt = header instanceof Number n ? n.intValue() : 0;
        boolean deadLetter = attempt >= RETRY_QUEUES.size() || isPermanent(failure);
        String exchange = deadLetter ? DLX : "";
        String routingKey = deadLetter ? KEY : RETRY_QUEUES.get(attempt);

        message.getMessageProperties().setHeader(ATTEMPT_HEADER, attempt + 1);
        message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        CorrelationData correlation = new CorrelationData();
        rabbitTemplate.send(exchange, routingKey, message, correlation);
        CorrelationData.Confirm confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
        if (!confirm.ack() || correlation.getReturned() != null) {
            throw new IllegalStateException("Broker did not accept rerouted message");
        }
        log.warn("Message {} failed on attempt {}; routed to {}", message.getMessageProperties().getMessageId(),
                attempt + 1, deadLetter ? KEY + ".dlq" : routingKey);
    }

    private static boolean isPermanent(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof JacksonException || t instanceof IllegalArgumentException
                    || (t instanceof ResponseStatusException status && status.getStatusCode().is4xxClientError())) {
                return true;
            }
        }
        return false;
    }
}
