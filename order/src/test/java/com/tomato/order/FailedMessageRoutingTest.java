package com.tomato.order;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest
class FailedMessageRoutingTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static GenericContainer<?> rabbit = new GenericContainer<>("rabbitmq:3.13-management-alpine")
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.rabbitmq.host", rabbit::getHost);
        r.add("spring.rabbitmq.port", () -> rabbit.getMappedPort(5672));
    }

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private RabbitAdmin rabbitAdmin;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void paymentForUnknownOrderGoesStraightToDeadLetterQueue() throws Exception {
        publish("payment.apply.requested",
                "{\"providerEventId\":\"evt_unknown\",\"orderId\":\"order_missing\",\"amount\":5}");

        await("dead letter", () -> count("order.dlq") == 1);
        assertEquals(0, count("order.q"));
        assertEquals(0, count("order.retry.5s"));
    }

    @Test
    void otherFailuresAreRetriedWithIncreasingDelay() throws Exception {
        jdbc.update("""
                INSERT INTO orders(id, customer_id, restaurant_id, status, total, dropoff_lat, dropoff_lng, pickup_lat, pickup_lng, payment_state)
                VALUES ('order_retry', 'c', 'restaurant_demo', 'READY', 5, 19, 72, 19, 72, 'PAID')
                """);
        // PostgreSQL rejects NUL characters, which stands in for a database failure while consuming.
        publish("dispatch.rider.assigned", "{\"orderId\":\"order_retry\",\"riderId\":\"bad\\u0000id\"}");

        await("first retry", () -> count("order.retry.5s") == 1);
        await("second retry", () -> count("order.retry.30s") == 1);
        assertEquals(0, count("order.q"));
    }

    private void publish(String type, String data) {
        rabbitTemplate.convertAndSend("tomato.events", type, "{\"eventId\":\"" + UUID.randomUUID()
                + "\",\"type\":\"" + type + "\",\"correlationId\":\"req_test\",\"data\":" + data + "}");
    }

    private long count(String queue) {
        return rabbitAdmin.getQueueInfo(queue).getMessageCount();
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (!condition.getAsBoolean()) {
            assertTrue(System.currentTimeMillis() < deadline, "Timed out waiting for " + what);
            Thread.sleep(50);
        }
    }
}
