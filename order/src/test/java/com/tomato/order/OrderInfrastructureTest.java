package com.tomato.order;

import com.sun.net.httpserver.HttpServer;
import com.tomato.order.application.OrderQueryService;
import com.tomato.order.application.StatusTransitionService;
import com.tomato.order.messaging.MessageCleanup;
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
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
        r.add("DISPATCH_BASE_URL", () -> "http://localhost:" + startSlowDispatch());
    }

    private static final CountDownLatch dispatchAsked = new CountDownLatch(1);
    private static final CountDownLatch dispatchMayAnswer = new CountDownLatch(1);

    private static int startSlowDispatch() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                dispatchAsked.countDown();
                try {
                    dispatchMayAnswer.await(1500, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                byte[] body = "{\"rider_id\":\"rider_1\"}".getBytes();
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server.getAddress().getPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Autowired
    private StatusTransitionService statusTransitionService;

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

    @Test
    void slowDispatchDoesNotLockTheOrderAndCancellationWins() throws Exception {
        insertOrder("order_slow", "READY", 1);
        CompletableFuture<Integer> pickup = CompletableFuture.supplyAsync(() -> {
            try {
                statusTransitionService.transition("order_slow", "PICKED_UP", null, "rider_1", "RIDER", null);
                return 200;
            } catch (ResponseStatusException e) {
                return e.getStatusCode().value();
            }
        });
        assertTrue(dispatchAsked.await(10, TimeUnit.SECONDS));

        statusTransitionService.transition("order_slow", "CANCELLED", "test", "admin", "ADMIN", null);
        assertFalse(pickup.isDone(), "The cancellation had to wait for Dispatch");
        dispatchMayAnswer.countDown();

        assertEquals(409, pickup.get(10, TimeUnit.SECONDS));
        assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM orders WHERE id = 'order_slow'", String.class));

        insertOrder("order_normal", "READY", 1);
        assertEquals("PICKED_UP", statusTransitionService
                .transition("order_normal", "PICKED_UP", null, "rider_1", "RIDER", null).status());
        assertEquals("DELIVERED", statusTransitionService
                .transition("order_normal", "DELIVERED", null, "rider_1", "RIDER", null).status());
    }

    @Test
    void ordersAreListedOnlyForTheirOwnPeople() {
        insertOrder("order_list", "READY", 2);
        jdbc.update("UPDATE orders SET customer_id = 'c_list', assigned_rider_id = 'r_list' WHERE id = 'order_list'");
        jdbc.update("INSERT INTO order_item(id, order_id, name, quantity, unit_price, line_total) VALUES ('i_list', 'order_list', 'Sev puri', 2, 80, 160)");
        jdbc.update("INSERT INTO order_audit(id, order_id, actor_id, from_status, to_status) VALUES "
                + "('al1', 'order_list', 'x', NULL, 'PLACED'), ('al2', 'order_list', 'x', 'PLACED', 'PLACED')");

        var own = orderQueryService.listOrders("c_list", "CUSTOMER");
        assertEquals(1, own.size());
        assertEquals("Sev puri", own.get(0).items().get(0).name());
        assertEquals(1, own.get(0).timeline().size());
        assertEquals("order_list", orderQueryService.listOrders("r_list", "RIDER").get(0).id());
        assertTrue(orderQueryService.listOrders("restaurant_demo", "RESTAURANT").stream().anyMatch(o -> o.id().equals("order_list")));
        for (String role : new String[]{"CUSTOMER", "RIDER", "RESTAURANT"}) {
            assertTrue(orderQueryService.listOrders("someone_else", role).isEmpty(), role);
        }
        assertEquals(4, orderQueryService.listRestaurants().size());
    }

    @Autowired
    private OrderQueryService orderQueryService;

    @Test
    void cleanupRemovesOnlyOldFinishedMessages() {
        UUID oldInbox = UUID.randomUUID(), newInbox = UUID.randomUUID();
        jdbc.update("INSERT INTO inbox(consumer, event_id, received_at) VALUES ('t', ?, now() - interval '8 days'), ('t', ?, now())", oldInbox, newInbox);
        for (String[] row : new String[][]{{"sent", "now() - interval '8 days'"}, {"waiting", "NULL"}}) {
            jdbc.update("INSERT INTO outbox(id, event_type, aggregate_id, aggregate_version, routing_key, payload, correlation_id, created_at, published_at, next_attempt_at) "
                    + "VALUES (?, 't', ?, 1, 't', '{}'::jsonb, 'c', now() - interval '9 days', " + row[1] + ", now() + interval '1 day')", UUID.randomUUID(), row[0]);
        }

        messageCleanup.deleteOldMessages();

        assertEquals(newInbox, jdbc.queryForObject("SELECT event_id FROM inbox WHERE consumer = 't'", UUID.class));
        assertEquals("waiting", jdbc.queryForObject("SELECT aggregate_id FROM outbox WHERE event_type = 't'", String.class));
    }

    @Autowired
    private MessageCleanup messageCleanup;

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
