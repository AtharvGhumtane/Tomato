package com.tomato.tracking;

import com.tomato.tracking.application.EtaEstimator;
import com.tomato.tracking.application.SubscriptionRegistry;
import com.tomato.tracking.application.TrackingService;
import com.tomato.tracking.messaging.LocationSubscriber;
import com.tomato.tracking.messaging.TrackingEventConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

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

    @Test
    void manyPingsCostOneQueryAndNobodyWatchingCostsNone() {
        send("order.created", CREATED, "o4");
        send("dispatch.rider.assigned", ASSIGNED.replace("r1", "r4"), "o4");
        JdbcTemplate db = spy(jdbc);
        SubscriptionRegistry registry = mock(SubscriptionRegistry.class);
        LocationSubscriber subscriber = new LocationSubscriber(db, new EtaEstimator(20, 1.4, 2), registry, new ObjectMapper());

        ping(subscriber, 19.01);
        subscriber.flush();
        verifyNoInteractions(db);

        when(registry.hasSubscribers()).thenReturn(true);
        when(registry.getActiveOrderIds()).thenReturn(Set.of("o4", "o_other"));
        for (int i = 0; i <= 100; i++) {
            ping(subscriber, 19.0 + i / 1000.0);
        }
        subscriber.flush();
        subscriber.flush();
        verify(db, times(1)).query(any(PreparedStatementCreator.class), any(RowMapper.class));
        verify(registry, times(1)).broadcastUpdate(eq("o4"), argThat(s -> s.rider_location().lat() == 19.1 && s.eta_minutes() != null));
    }

    private void ping(LocationSubscriber subscriber, double lat) {
        subscriber.onMessage(new DefaultMessage("loc:updates".getBytes(),
                ("{\"riderId\":\"r4\",\"lat\":" + lat + ",\"lng\":72.87}").getBytes()), null);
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
