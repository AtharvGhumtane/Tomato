package com.tomato.dispatch.config;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EVENTS_EXCHANGE = "tomato.events";
    public static final String RETRY_EXCHANGE = "tomato.retry.return";
    public static final String DLX_EXCHANGE = "tomato.dlx";
    public static final String DISPATCH_QUEUE = "dispatch.q";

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
    public Queue dispatchQueue() {
        return QueueBuilder.durable(DISPATCH_QUEUE).build();
    }

    @Bean
    public Binding dispatchReadyBinding(Queue dispatchQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(dispatchQueue).to(eventsExchange).with("order.ready");
    }

    @Bean
    public Binding dispatchCancelledBinding(Queue dispatchQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(dispatchQueue).to(eventsExchange).with("order.cancelled");
    }

    @Bean
    public Binding dispatchPickedUpBinding(Queue dispatchQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(dispatchQueue).to(eventsExchange).with("order.picked_up");
    }

    @Bean
    public Binding dispatchDeliveredBinding(Queue dispatchQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(dispatchQueue).to(eventsExchange).with("order.delivered");
    }

    @Bean
    public Binding dispatchRetryReturnBinding(Queue dispatchQueue, DirectExchange retryExchange) {
        return BindingBuilder.bind(dispatchQueue).to(retryExchange).with("dispatch");
    }

    @Bean
    public Queue dispatchDlq() {
        return QueueBuilder.durable("dispatch.dlq").build();
    }

    @Bean
    public Binding dispatchDlqBinding(Queue dispatchDlq, DirectExchange dlxExchange) {
        return BindingBuilder.bind(dispatchDlq).to(dlxExchange).with("dispatch");
    }
}
