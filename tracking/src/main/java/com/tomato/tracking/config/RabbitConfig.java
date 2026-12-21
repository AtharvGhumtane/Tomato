package com.tomato.tracking.config;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class RabbitConfig {

    public static final String EVENTS_EXCHANGE = "tomato.events";
    public static final String RETRY_EXCHANGE = "tomato.retry.return";
    public static final String DLX_EXCHANGE = "tomato.dlx";
    public static final String TRACKING_QUEUE = "tracking.q";

    @Bean
    public TopicExchange eventsExchange() {
        return new TopicExchange(EVENTS_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange retryExchange() {
        return new DirectExchange(RETRY_EXCHANGE, true, false);
    }

    @Bean
    public DirectExchange dlxExchange() {
        return new DirectExchange(DLX_EXCHANGE, true, false);
    }

    @Bean
    public Queue trackingQueue() {
        return QueueBuilder.durable(TRACKING_QUEUE).build();
    }

    @Bean
    public Declarables trackingBindings(Queue trackingQueue, TopicExchange eventsExchange,
                                        DirectExchange retryExchange, DirectExchange dlxExchange) {
        List<String> keys = List.of(
                "order.created", "order.accepted", "order.ready",
                "order.picked_up", "order.delivered", "order.cancelled",
                "dispatch.rider.assigned", "dispatch.cancelled"
        );
        Queue dlq = QueueBuilder.durable("tracking.dlq").build();
        Declarables declarables = new Declarables(dlq, BindingBuilder.bind(dlq).to(dlxExchange).with("tracking"),
                BindingBuilder.bind(trackingQueue).to(retryExchange).with("tracking"));
        keys.forEach(k -> declarables.getDeclarables().add(BindingBuilder.bind(trackingQueue).to(eventsExchange).with(k)));
        return declarables;
    }
}
