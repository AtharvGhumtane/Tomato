package com.tomato.payment.config;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EVENTS_EXCHANGE = "tomato.events";
    public static final String RETRY_EXCHANGE = "tomato.retry.return";
    public static final String DLX_EXCHANGE = "tomato.dlx";
    public static final String PAYMENT_QUEUE = "payment.q";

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
    public Queue paymentQueue() {
        return QueueBuilder.durable(PAYMENT_QUEUE).build();
    }

    @Bean
    public Binding paymentResultBinding(Queue paymentQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(paymentQueue).to(eventsExchange).with("order.payment.result");
    }

    @Bean
    public Binding paymentRefundBinding(Queue paymentQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(paymentQueue).to(eventsExchange).with("order.refund.required");
    }

    @Bean
    public Binding paymentCancelledBinding(Queue paymentQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(paymentQueue).to(eventsExchange).with("order.cancelled");
    }

    @Bean
    public Binding paymentRetryReturnBinding(Queue paymentQueue, DirectExchange retryExchange) {
        return BindingBuilder.bind(paymentQueue).to(retryExchange).with("payment");
    }

    @Bean
    public Queue paymentDlq() {
        return QueueBuilder.durable("payment.dlq").build();
    }

    @Bean
    public Binding paymentDlqBinding(Queue paymentDlq, DirectExchange dlxExchange) {
        return BindingBuilder.bind(paymentDlq).to(dlxExchange).with("payment");
    }
}
