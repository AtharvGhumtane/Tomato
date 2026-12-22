package com.tomato.dispatch;

import com.tomato.dispatch.application.DispatchService;
import com.tomato.dispatch.application.LocationService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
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
@SpringBootTest(properties = "DISPATCH_SEARCH_POLL_MS=600000")
class OutboxOptionalConsumerTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static GenericContainer<?> rabbit = new GenericContainer<>("rabbitmq:3.13-management-alpine")
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.rabbitmq.host", rabbit::getHost);
        r.add("spring.rabbitmq.port", () -> rabbit.getMappedPort(5672));
        r.add("spring.data.redis.host", redis::getHost);
        r.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        r.add("spring.data.redis.password", () -> "");
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private LocationService locationService;

    @Autowired
    private RabbitAdmin rabbitAdmin;

    @Test
    void eventsWithoutConsumersArePublishedButMissingRequiredConsumerIsRetried() throws Exception {
        jdbc.update("INSERT INTO rider(id, capacity) VALUES ('r1', 2)");
        locationService.recordLocation("r1", 19.076, 72.8777);
        dispatchService.recordOrderReady(UUID.randomUUID(), "order_1", 1, 19.076, 72.8777);
        String offerId = dispatchService.tryCreateOffer("order_1").orElseThrow();
        dispatchService.acceptOffer("r1", offerId);
        dispatchService.handleOrderDelivered(UUID.randomUUID(), "order_1", 3);

        await("optional events", () -> published("dispatch.offer.created") && published("dispatch.rider.released"));

        // rider.assigned has required consumers: with no queue bound it must stay pending, not be marked sent.
        await("failed attempt", () -> jdbc.queryForObject(
                "SELECT attempts FROM outbox WHERE routing_key = 'dispatch.rider.assigned'", Integer.class) > 0);
        assertFalse(published("dispatch.rider.assigned"));

        Queue queue = new Queue("test.assigned");
        rabbitAdmin.declareQueue(queue);
        rabbitAdmin.declareBinding(BindingBuilder.bind(queue).to(new TopicExchange("tomato.events")).with("dispatch.rider.assigned"));
        await("required event after binding", () -> published("dispatch.rider.assigned"));
        assertEquals(0, rabbitAdmin.getQueueInfo("dispatch.dlq").getMessageCount());
    }

    private boolean published(String routingKey) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT bool_and(published_at IS NOT NULL) FROM outbox WHERE routing_key = ?", Boolean.class, routingKey));
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (!condition.getAsBoolean()) {
            assertTrue(System.currentTimeMillis() < deadline, "Timed out waiting for " + what);
            Thread.sleep(50);
        }
    }
}
