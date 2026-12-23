package com.tomato.dispatch;

import com.tomato.dispatch.application.DispatchService;
import com.tomato.dispatch.api.InternalRiderController;
import com.tomato.dispatch.api.RiderController;
import com.tomato.dispatch.application.LocationService;
import com.tomato.dispatch.application.SlotAudit;
import com.tomato.dispatch.application.SurgeMonitor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(properties = {
        "DISPATCH_SEARCH_POLL_MS=600000",
        "DISPATCH_EXPIRY_POLL_MS=600000",
        "OUTBOX_POLL_MS=600000",
        "OFFLINE_REAPER_MS=600000",
        "SURGE_REFRESH_MS=600000"
})
class DispatchRaceTest {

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

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private LocationService locationService;

    @Autowired
    private SurgeMonitor surgeMonitor;

    @Autowired
    private SlotAudit slotAudit;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    void resetState() {
        jdbc.execute("DELETE FROM dispatch_audit; DELETE FROM assignment; DELETE FROM offer; DELETE FROM dispatch_job; DELETE FROM outbox; DELETE FROM inbox; DELETE FROM rider;");
        redisTemplate.getConnectionFactory().getConnection().serverCommands().flushDb();
        surgeMonitor.refresh();
    }

    private void seedRider(String id, int capacity, double lat, double lng) {
        jdbc.update("INSERT INTO rider(id, capacity, used_slots, enabled) VALUES (?, ?, 0, TRUE)", id, capacity);
        locationService.recordLocation(id, lat, lng);
    }

    @Test
    void twoWorkersOnOneOrderCreateExactlyOneOffer() throws Exception {
        seedRider("r1", 2, 19.076, 72.8777);
        String orderId = "order_" + UUID.randomUUID();
        dispatchService.recordOrderReady(UUID.randomUUID(), orderId, 1, 19.076, 72.8777);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        Future<Optional<String>> f1 = pool.submit(() -> { barrier.await(); return dispatchService.tryCreateOffer(orderId); });
        Future<Optional<String>> f2 = pool.submit(() -> { barrier.await(); return dispatchService.tryCreateOffer(orderId); });

        Optional<String> o1 = f1.get(10, TimeUnit.SECONDS);
        Optional<String> o2 = f2.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        assertEquals(1, (o1.isPresent() ? 1 : 0) + (o2.isPresent() ? 1 : 0));
        Integer pending = jdbc.queryForObject("SELECT count(*) FROM offer WHERE order_id = ? AND status = 'PENDING'", Integer.class, orderId);
        assertEquals(1, pending);
        Integer used = jdbc.queryForObject("SELECT used_slots FROM rider WHERE id = 'r1'", Integer.class);
        assertEquals(1, used);
    }

    @Test
    void twoOrdersForLastCapacitySlotAllowExactlyOne() throws Exception {
        seedRider("r_cap1", 1, 19.076, 72.8777);
        String oA = "order_a_" + UUID.randomUUID();
        String oB = "order_b_" + UUID.randomUUID();
        dispatchService.recordOrderReady(UUID.randomUUID(), oA, 1, 19.076, 72.8777);
        dispatchService.recordOrderReady(UUID.randomUUID(), oB, 1, 19.076, 72.8777);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        Future<Optional<String>> fA = pool.submit(() -> { barrier.await(); return dispatchService.tryCreateOffer(oA); });
        Future<Optional<String>> fB = pool.submit(() -> { barrier.await(); return dispatchService.tryCreateOffer(oB); });

        int offered = (fA.get(10, TimeUnit.SECONDS).isPresent() ? 1 : 0)
                + (fB.get(10, TimeUnit.SECONDS).isPresent() ? 1 : 0);
        pool.shutdown();

        assertEquals(1, offered, "Only one order may reserve the single capacity slot");
        Integer used = jdbc.queryForObject("SELECT used_slots FROM rider WHERE id = 'r_cap1'", Integer.class);
        assertEquals(1, used);
    }

    @Test
    void acceptAfterDeadlineExpiresAndReleasesSlot() {
        seedRider("r_exp", 1, 19.076, 72.8777);
        String orderId = "order_exp_" + UUID.randomUUID();
        dispatchService.recordOrderReady(UUID.randomUUID(), orderId, 1, 19.076, 72.8777);
        String offerId = dispatchService.tryCreateOffer(orderId).orElseThrow();

        // Force deadline past DB clock_timestamp()
        jdbc.update("UPDATE offer SET expires_at = clock_timestamp() - interval '1 second' WHERE id = ?", offerId);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> dispatchService.acceptOffer("r_exp", offerId));
        assertEquals(HttpStatus.GONE, ex.getStatusCode());

        assertEquals("EXPIRED", jdbc.queryForObject("SELECT status FROM offer WHERE id = ?", String.class, offerId));
        assertEquals(0, jdbc.queryForObject("SELECT used_slots FROM rider WHERE id = 'r_exp'", Integer.class));
        assertEquals("SEARCHING", jdbc.queryForObject("SELECT status FROM dispatch_job WHERE order_id = ?", String.class, orderId));
    }

    @Test
    void acceptAfterTheWorkerExpiredTheOfferIsAlsoGoneAndTheNextRiderGetsIt() {
        seedRider("r_slow", 1, 19.076, 72.8777);
        seedRider("r_next", 1, 19.080, 72.8777);
        ready("late", 19.076, 19.1);
        String offerId = dispatchService.tryCreateOffer("late").orElseThrow();
        jdbc.update("UPDATE offer SET expires_at = clock_timestamp() - interval '1 second' WHERE id = ?", offerId);
        assertEquals(1, dispatchService.expireDueOffers());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> dispatchService.acceptOffer("r_slow", offerId));
        assertEquals(HttpStatus.GONE, ex.getStatusCode());
        assertEquals("r_next", offeredRider("late"));
    }

    @Test
    void duplicateAcceptIsIdempotent() {
        seedRider("r_dup", 2, 19.076, 72.8777);
        String orderId = "order_dup_" + UUID.randomUUID();
        dispatchService.recordOrderReady(UUID.randomUUID(), orderId, 1, 19.076, 72.8777);
        String offerId = dispatchService.tryCreateOffer(orderId).orElseThrow();

        var r1 = dispatchService.acceptOffer("r_dup", offerId);
        var r2 = dispatchService.acceptOffer("r_dup", offerId);

        assertEquals("ASSIGNED", r1.status());
        assertEquals("ASSIGNED", r2.status());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM assignment WHERE order_id = ? AND status = 'ACTIVE'", Integer.class, orderId));
        assertEquals(1, jdbc.queryForObject("SELECT used_slots FROM rider WHERE id = 'r_dup'", Integer.class));
    }

    @Test
    void cancelRacingAgainstAcceptEndsCancelledWithZeroUsedSlots() throws Exception {
        seedRider("r_cancel", 1, 19.076, 72.8777);
        String orderId = "order_cancel_" + UUID.randomUUID();
        dispatchService.recordOrderReady(UUID.randomUUID(), orderId, 1, 19.076, 72.8777);
        String offerId = dispatchService.tryCreateOffer(orderId).orElseThrow();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        AtomicInteger acceptResult = new AtomicInteger(0);
        Future<?> fAccept = pool.submit(() -> {
            try {
                barrier.await();
                dispatchService.acceptOffer("r_cancel", offerId);
                acceptResult.set(200);
            } catch (ResponseStatusException ex) {
                acceptResult.set(ex.getStatusCode().value());
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        Future<?> fCancel = pool.submit(() -> {
            try {
                barrier.await();
                dispatchService.handleOrderCancelled(UUID.randomUUID(), orderId, 2, "customer cancel");
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        fAccept.get(10, TimeUnit.SECONDS);
        fCancel.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM dispatch_job WHERE order_id = ?", String.class, orderId));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM assignment WHERE order_id = ? AND status = 'ACTIVE'", Integer.class, orderId));
        assertEquals(0, jdbc.queryForObject("SELECT used_slots FROM rider WHERE id = 'r_cancel'", Integer.class));
    }

    @Test
    void findsAvailableRiderBeyondTop50AndAcrossExpandingRadius() {
        // 60 closest riders within 1km are full (capacity=1, used_slots=1);
        // 61st rider at ~2.2km (in 3km radius) has free capacity and MUST be offered.
        for (int i = 0; i < 60; i++) {
            String rid = String.format("full_%02d", i);
            jdbc.update("INSERT INTO rider(id, capacity, used_slots, enabled) VALUES (?, 1, 1, TRUE)", rid);
            locationService.recordLocation(rid, 19.076 + (i % 10) * 0.0002, 72.8777 + (i / 10) * 0.0002);
        }
        seedRider("far_free", 1, 19.096, 72.8777); // ~2.22km north -> 3km radius

        String orderId = "order_expand_" + UUID.randomUUID();
        dispatchService.recordOrderReady(UUID.randomUUID(), orderId, 1, 19.076, 72.8777);
        String offerId = dispatchService.tryCreateOffer(orderId).orElseThrow();

        String offeredRider = jdbc.queryForObject("SELECT rider_id FROM offer WHERE id = ?", String.class, offerId);
        assertEquals("far_free", offeredRider);
    }

    @Test
    void secondOrderGoesToRiderAlreadyCollectingNearby() {
        seedRider("r_collecting", 2, 19.0780, 72.8777);   // ~220 m away
        ready("first", 19.0760, 19.1000);
        dispatchService.acceptOffer("r_collecting", dispatchService.tryCreateOffer("first").orElseThrow());
        seedRider("r_nearest", 2, 19.0760, 72.8777);      // at the restaurant

        ready("far_dropoff", 19.0760, 19.2000);
        assertEquals("r_nearest", offeredRider("far_dropoff"));

        ready("second", 19.0761, 19.1010);
        assertEquals("r_collecting", offeredRider("second"));
        var offer = dispatchService.listActiveOffersForRider("r_collecting").get(0);
        assertEquals("first", offer.batched_with_order_id());
        assertEquals(new DispatchService.Place(19.1010, 72.8777), offer.dropoff());
    }

    @Test
    void noBatchingOnceCollectedOrWhenClearlyFartherThanTheNearestRider() {
        seedRider("r_collected", 2, 19.0780, 72.8777);
        ready("first", 19.0760, 19.1000);
        dispatchService.acceptOffer("r_collected", dispatchService.tryCreateOffer("first").orElseThrow());
        seedRider("r_nearest", 2, 19.0760, 72.8777);

        locationService.recordLocation("r_collected", 19.0800, 72.8777); // ~440 m: beyond the tolerance
        ready("second", 19.0760, 19.1000);
        assertEquals("r_nearest", offeredRider("second"));

        locationService.recordLocation("r_collected", 19.0770, 72.8777);
        dispatchService.handleOrderPickedUp("first");
        ready("third", 19.0760, 19.1000);
        assertEquals("r_nearest", offeredRider("third"));
    }

    @Test
    void surgeWidensSearchAndServesLongestWaitingFirst() {
        ready("o3", 19.076, 19.1);
        ready("o1", 19.076, 19.1);
        ready("o2", 19.076, 19.1);
        jdbc.update("UPDATE dispatch_job SET created_at = clock_timestamp() - interval '9 minutes' WHERE order_id = 'o1'");
        jdbc.update("UPDATE dispatch_job SET created_at = clock_timestamp() - interval '5 minutes' WHERE order_id = 'o2'");
        assertEquals(List.of("o1", "o2", "o3"), dispatchService.claimDueSearchingJobs(10));

        seedRider("r_12km", 1, 19.184, 72.8777);
        assertTrue(dispatchService.tryCreateOffer("o1").isEmpty(), "12 km is out of reach normally");
        surgeMonitor.refresh();
        assertTrue(surgeMonitor.isSurge(19.076, 72.8777));
        assertEquals("r_12km", offeredRider("o1"));
    }

    @Test
    void freedSlotLetsNearbyWaitingOrderRetryImmediately() {
        seedRider("r_busy", 1, 19.076, 72.8777);
        ready("active", 19.076, 19.1);
        dispatchService.acceptOffer("r_busy", dispatchService.tryCreateOffer("active").orElseThrow());
        ready("waiting", 19.076, 19.1);
        assertTrue(dispatchService.tryCreateOffer("waiting").isEmpty());
        assertTrue(dispatchService.claimDueSearchingJobs(10).isEmpty(), "Still in backoff");

        dispatchService.handleOrderDelivered(UUID.randomUUID(), "active", 5);

        assertEquals(List.of("waiting"), dispatchService.claimDueSearchingJobs(10));
    }

    @Test
    void approvedRidersComeOnlineOnlyByReportingTheirLocation() {
        MockHttpServletRequest asRider = new MockHttpServletRequest();
        asRider.setAttribute("actorId", "r_new");
        asRider.setAttribute("actorRole", "RIDER");
        var here = new RiderController.LocationRequest(19.076, 72.8777, null);
        ResponseStatusException notApproved = assertThrows(ResponseStatusException.class,
                () -> riderController.updateLocation("r_new", here, asRider));
        assertEquals(403, notApproved.getStatusCode().value());
        assertTrue(locationService.onlineRiderPositions().isEmpty());

        var approval = new InternalRiderController.ProvisionRiderRequest("r_new", 2, null, null);
        internalRiderController.provision(approval);
        internalRiderController.provision(approval);
        assertTrue(locationService.onlineRiderPositions().isEmpty(), "Approval alone must not bring a rider online");

        riderController.updateLocation("r_new", here, asRider);
        assertEquals(Set.of("r_new"), locationService.onlineRiderPositions().keySet());

        jdbc.update("DELETE FROM rider WHERE id = 'r_new'");
        riderController.updateLocation("r_new", here, asRider); // Only the first ping reads PostgreSQL

        internalRiderController.provision(new InternalRiderController.ProvisionRiderRequest("r_eval", 2, 19.076, 72.8777));
        assertEquals(Set.of("r_new", "r_eval"), locationService.onlineRiderPositions().keySet());
    }

    @Autowired
    private RiderController riderController;

    @Autowired
    private InternalRiderController internalRiderController;

    @Test
    void slotAuditFindsOnlyWrongCounters() {
        seedRider("r_ok", 2, 19.076, 72.8777);
        ready("a", 19.076, 19.1);
        dispatchService.acceptOffer("r_ok", dispatchService.tryCreateOffer("a").orElseThrow());
        ready("b", 19.076, 19.1);
        dispatchService.tryCreateOffer("b").orElseThrow();
        assertEquals(List.of(), slotAudit.findMismatches());

        jdbc.update("INSERT INTO rider(id, capacity, used_slots, enabled) VALUES ('r_stuck', 2, 1, TRUE)");
        assertEquals(List.of(new SlotAudit.Mismatch("r_stuck", 1, 0)), slotAudit.findMismatches());
    }

    private void ready(String orderId, double pickupLat, double dropoffLat) {
        dispatchService.recordOrderReady(UUID.randomUUID(), orderId, 1, pickupLat, 72.8777, dropoffLat, 72.8777);
    }

    private String offeredRider(String orderId) {
        String offerId = dispatchService.tryCreateOffer(orderId).orElseThrow();
        return jdbc.queryForObject("SELECT rider_id FROM offer WHERE id = ?", String.class, offerId);
    }
}
