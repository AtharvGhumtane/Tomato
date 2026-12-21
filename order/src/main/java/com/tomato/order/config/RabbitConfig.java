package com.tomato.order.config;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EVENTS_EXCHANGE = "tomato.events";
    public static final String RETRY_EXCHANGE = "tomato.retry.return";
    public static final String DLX_EXCHANGE = "tomato.dlx";
    public static final String ORDER_QUEUE = "order.q";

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
    public Queue orderQueue() {
        return QueueBuilder.durable(ORDER_QUEUE).build();
    }

    @Bean
    public Binding orderPaymentApplyBinding(Queue orderQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(orderQueue).to(eventsExchange).with("payment.apply.requested");
    }

    @Bean
    public Binding orderRiderAssignedBinding(Queue orderQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(orderQueue).to(eventsExchange).with("dispatch.rider.assigned");
    }

    @Bean
    public Binding orderDispatchCancelledBinding(Queue orderQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(orderQueue).to(eventsExchange).with("dispatch.cancelled");
    }

    @Bean
    public Binding orderRetryReturnBinding(Queue orderQueue, DirectExchange retryExchange) {
        return BindingBuilder.bind(orderQueue).to(retryExchange).with("order");
    }

    @Bean
    public Queue orderDlq() {
        return QueueBuilder.durable("order.dlq").build();
    }

    @Bean
    public Binding orderDlqBinding(Queue orderDlq, DirectExchange dlxExchange) {
        return BindingBuilder.bind(orderDlq).to(dlxExchange).with("order");
    }
}
