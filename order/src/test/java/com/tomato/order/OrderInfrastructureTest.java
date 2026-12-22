package com.tomato.order;

import com.tomato.order.persistence.OrderAuditRepository;
import com.tomato.order.persistence.OrderRepository;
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

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest
class OrderInfrastructureTest {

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

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderAuditRepository orderAuditRepository;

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

    @Test
    void supportQueriesFindActiveOrderAndRealStatusStart() {
        insertOrder("order_old_active", "READY", 60);
        insertOrder("order_new_done", "DELIVERED", 5);
        assertEquals("order_old_active", orderRepository.findMostRelevantForCustomer("c_support").orElseThrow().getId());
        assertTrue(orderRepository.findMostRelevantForCustomer("c_nobody").isEmpty());

        insertAudit("a1", "ACCEPTED", "READY", 30);
        insertAudit("a2", "READY", "READY", 1); // Payment audit: not a status change
        Instant since = orderAuditRepository.findStatusSince("order_old_active", "READY").orElseThrow();
        assertEquals(30, Duration.between(since, Instant.now()).toMinutes());
    }

    private void insertOrder(String id, String status, int minutesAgo) {
        jdbc.update("""
                INSERT INTO orders(id, customer_id, restaurant_id, status, total, dropoff_lat, dropoff_lng, pickup_lat, pickup_lng, payment_state, created_at)
                VALUES (?, 'c_support', 'restaurant_demo', ?, 5, 19, 72, 19, 72, 'PAID', clock_timestamp() - make_interval(mins => ?))
                """, id, status, minutesAgo);
    }

    private void insertAudit(String id, String from, String to, int minutesAgo) {
        jdbc.update("""
                INSERT INTO order_audit(id, order_id, actor_id, from_status, to_status, created_at)
                VALUES (?, 'order_old_active', 'x', ?, ?, clock_timestamp() - make_interval(mins => ?))
                """, id, from, to, minutesAgo);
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
