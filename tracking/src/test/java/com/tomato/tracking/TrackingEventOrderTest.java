package com.tomato.tracking;

import com.tomato.tracking.application.TrackingService;
import com.tomato.tracking.messaging.TrackingEventConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class TrackingEventOrderTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.data.redis.host", redis::getHost);
        r.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        r.add("spring.data.redis.password", () -> "");
    }

    private static final String CREATED = "{\"orderId\":\"%s\",\"customerId\":\"c1\",\"status\":\"PLACED\",\"orderVersion\":1,\"pickup\":{\"lat\":19.07,\"lng\":72.87},\"dropoff\":{\"lat\":19.08,\"lng\":72.88}}";
    private static final String ACCEPTED = "{\"orderId\":\"%s\",\"status\":\"ACCEPTED\",\"orderVersion\":3}";
    private static final String ASSIGNED = "{\"orderId\":\"%s\",\"riderId\":\"r1\"}";

    @Autowired
    private TrackingEventConsumer consumer;

    @Autowired
    private TrackingService trackingService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void eventsBeforeOrderCreatedAreKept() {
        send("order.accepted", ACCEPTED, "o1");
        send("dispatch.rider.assigned", ASSIGNED, "o1");
        send("order.created", CREATED, "o1");
        assertTracked("o1");
    }

    @Test
    void riderAssignedFirstDoesNotHideOrderStatus() {
        send("dispatch.rider.assigned", ASSIGNED, "o2");
        assertEquals("READY", trackingService.buildSnapshotFromProjection("o2").status());
        send("order.created", CREATED, "o2");
        send("order.accepted", ACCEPTED, "o2");
        assertTracked("o2");
    }

    @Test
    void unknownDropoffGivesNoEtaInsteadOfFailing() {
        send("dispatch.rider.assigned", ASSIGNED, "o3");
        assertNull(trackingService.buildSnapshotFromProjection("o3").eta_minutes());
    }

    private void assertTracked(String orderId) {
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM tracking_order WHERE order_id = ?", orderId);
        assertEquals("ACCEPTED", row.get("status"));
        assertEquals(3L, row.get("order_version"));
        assertEquals("r1", row.get("rider_id"));
        assertEquals("c1", row.get("customer_id"));
        assertEquals(19.08, row.get("dropoff_lat"));
        assertEquals(19.07, row.get("pickup_lat"));
    }

    private void send(String type, String data, String orderId) {
        consumer.onEvent("{\"eventId\":\"" + UUID.randomUUID() + "\",\"type\":\"" + type
                + "\",\"data\":" + data.formatted(orderId) + "}");
    }
}
