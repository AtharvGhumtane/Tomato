package com.tomato.dispatch.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final LocationService locationService;
    private final SurgeMonitor surgeMonitor;
    private final double batchToleranceKm;

    /**
     * @param batchToleranceKm how much farther than the nearest rider a batching rider may be; negative turns
     *                         batching off
     */
    public DispatchService(JdbcTemplate jdbc, TransactionTemplate tx, LocationService locationService,
                           SurgeMonitor surgeMonitor,
                           @Value("${DISPATCH_BATCH_TOLERANCE_KM:0.3}") double batchToleranceKm) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.locationService = locationService;
        this.surgeMonitor = surgeMonitor;
        this.batchToleranceKm = batchToleranceKm;
    }

    public record OfferView(String offer_id, String order_id, String expires_at, String batched_with_order_id,
                            Place pickup, Place dropoff) {}
    public record Place(double lat, double lng) {}
    public record AcceptResult(String offer_id, String order_id, String rider_id, String status) {}
    public record AssignmentView(String order_id, String rider_id, String offer_id, String assignment_id, String status) {}

    public boolean recordOrderReady(UUID eventId, String orderId, long version, double pickupLat, double pickupLng) {
        return recordOrderReady(eventId, orderId, version, pickupLat, pickupLng, null, null);
    }

    public boolean recordOrderReady(UUID eventId, String orderId, long version, double pickupLat, double pickupLng,
                                    Double dropoffLat, Double dropoffLng) {
        Boolean shouldSearch = tx.execute(status -> {
            int inserted = jdbc.update(
                    "INSERT INTO inbox(consumer, event_id, received_at) VALUES ('dispatch.ready', ?, clock_timestamp()) ON CONFLICT DO NOTHING",
                    eventId);
            if (inserted == 0) {
                return false;
            }
            jdbc.update("""
                    INSERT INTO dispatch_job(order_id, status, order_version, pickup_lat, pickup_lng, search_round, next_attempt_at, created_at, updated_at)
                    VALUES (?, 'SEARCHING', ?, ?, ?, 0, clock_timestamp(), clock_timestamp(), clock_timestamp())
                    ON CONFLICT (order_id) DO NOTHING
                    """, orderId, version, pickupLat, pickupLng);

            Map<String, Object> job = jdbc.queryForMap(
                    "SELECT status, order_version FROM dispatch_job WHERE order_id = ? FOR UPDATE", orderId);
            String curStatus = (String) job.get("status");
            long curVersion = ((Number) job.get("order_version")).longValue();
            if ("CANCELLED".equals(curStatus) || "COMPLETED".equals(curStatus) || version < curVersion) {
                return false;
            }
            if ("ASSIGNED".equals(curStatus) || "OFFERED".equals(curStatus)) {
                return false;
            }
            jdbc.update("""
                    UPDATE dispatch_job
                    SET pickup_lat = ?, pickup_lng = ?, dropoff_lat = ?, dropoff_lng = ?, order_version = ?, next_attempt_at = clock_timestamp(), updated_at = clock_timestamp()
                    WHERE order_id = ?
                    """, pickupLat, pickupLng, dropoffLat, dropoffLng, version, orderId);
            return true;
        });
        return Boolean.TRUE.equals(shouldSearch);
    }

    /**
     * Queue-driven immediate first search or poller retry.
     * Performs Redis GEO lookup OUTSIDE the database transaction, then locks job -> rider.
     */
    public Optional<String> tryCreateOffer(String orderId) {
        Map<String, Object> snapshot = jdbc.query(
                "SELECT status, pickup_lat, pickup_lng, order_version, search_round FROM dispatch_job WHERE order_id = ?",
                rs -> rs.next() ? Map.<String, Object>of(
                        "status", rs.getString("status"),
                        "lat", rs.getDouble("pickup_lat"),
                        "lng", rs.getDouble("pickup_lng"),
                        "version", rs.getLong("order_version"),
                        "round", rs.getInt("search_round")
                ) : null,
                orderId);
        if (snapshot == null || !"SEARCHING".equals(snapshot.get("status"))) {
            return Optional.empty();
        }

        double lat = (Double) snapshot.get("lat");
        double lng = (Double) snapshot.get("lng");
        long observedVersion = (Long) snapshot.get("version");
        int round = (Integer) snapshot.get("round");

        Set<String> checked = new HashSet<>(jdbc.queryForList(
                "SELECT rider_id FROM offer WHERE order_id = ? AND round = ?",
                String.class, orderId, round));

        // Expand across 1, 3, 5, 10 km outside DB locks; pre-filter riders with free DB slots to avoid wasted tx
        boolean surge = surgeMonitor.isSurge(lat, lng);
        int[] radiiKm = surge ? new int[]{1, 3, 5, 10, 15} : new int[]{1, 3, 5, 10};
        for (int radiusKm : radiiKm) {
            List<LocationService.NearbyRider> nearby = locationService.findNearbyFreshRidersByRadius(lat, lng, radiusKm, checked);
            if (nearby.isEmpty()) {
                continue;
            }
            List<String> nearbyIds = nearby.stream().map(LocationService.NearbyRider::id).toList();
            checked.addAll(nearbyIds);

            Set<String> eligibleSet = findEligibleRiderIds(nearbyIds);
            List<LocationService.NearbyRider> eligible = nearby.stream().filter(r -> eligibleSet.contains(r.id())).toList();

            Optional<Batch> batch = findBatch(orderId, eligible);
            if (batch.isPresent()) {
                try {
                    Optional<String> offerId = createOfferTx(orderId, batch.get().riderId(), observedVersion, round, batch.get().firstOrderId());
                    if (offerId.isPresent()) {
                        return offerId;
                    }
                } catch (Exception e) {
                    log.debug("Batch offer failed for order={}: {}", orderId, e.getMessage()); // Fall back to nearest
                }
            }

            for (LocationService.NearbyRider candidate : eligible) {
                String riderId = candidate.id();
                try {
                    Optional<String> offerId = createOfferTx(orderId, riderId, observedVersion, round, null);
                    if (offerId.isPresent()) {
                        return offerId;
                    }
                } catch (Exception e) {
                    log.debug("Offer attempt failed for order={} rider={}: {}", orderId, riderId, e.getMessage());
                    String currentStatus = jdbc.queryForObject(
                            "SELECT status FROM dispatch_job WHERE order_id = ?", String.class, orderId);
                    if (!"SEARCHING".equals(currentStatus)) {
                        return Optional.empty();
                    }
                }
            }
        }

        // No eligible rider offered across all radii: schedule bounded retry and increment round
        tx.executeWithoutResult(status -> {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT status, search_round FROM dispatch_job WHERE order_id = ? FOR UPDATE", orderId);
            if (!rows.isEmpty() && "SEARCHING".equals(rows.get(0).get("status"))) {
                int currentRound = ((Number) rows.get(0).get("search_round")).intValue();
                long backoffSec = surgeMonitor.worthFastRetry(lat, lng) ? 2L : Math.min(30L, 2L + currentRound * 2L);
                jdbc.update("""
                        UPDATE dispatch_job
                        SET search_round = search_round + 1,
                            next_attempt_at = clock_timestamp() + (? || ' seconds')::interval,
                            lease_until = NULL,
                            lease_owner = NULL,
                            updated_at = clock_timestamp()
                        WHERE order_id = ?
                        """, String.valueOf(backoffSec), orderId);
            }
        });
        return Optional.empty();
    }

    private record Batch(String riderId, String firstOrderId) {}

    /**
     * Finds a rider who is still on the way to collect exactly one order that this one fits with, and who is
     * almost as close as the nearest free rider.
     */
    private Optional<Batch> findBatch(String orderId, List<LocationService.NearbyRider> eligible) {
        if (batchToleranceKm < 0 || eligible.isEmpty()) {
            return Optional.empty();
        }
        double maxDistanceKm = eligible.get(0).distanceKm() + batchToleranceKm;
        List<String> riderIds = eligible.stream().filter(r -> r.distanceKm() <= maxDistanceKm)
                .map(LocationService.NearbyRider::id).toList();

        Map<String, Batch> byRider = new HashMap<>();
        jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    SELECT a.rider_id, first.order_id,
                           first.pickup_lat, first.pickup_lng, first.dropoff_lat, first.dropoff_lng,
                           second.pickup_lat AS lat2, second.pickup_lng AS lng2,
                           second.dropoff_lat AS drop_lat2, second.dropoff_lng AS drop_lng2
                    FROM assignment a
                    JOIN rider r ON r.id = a.rider_id AND r.used_slots = 1
                    JOIN dispatch_job first ON first.order_id = a.order_id
                    JOIN dispatch_job second ON second.order_id = ?
                    WHERE a.rider_id = ANY (?) AND a.status = 'ACTIVE' AND a.picked_up_at IS NULL
                      AND first.dropoff_lat IS NOT NULL AND second.dropoff_lat IS NOT NULL
                    """);
            ps.setString(1, orderId);
            ps.setArray(2, con.createArrayOf("text", riderIds.toArray(String[]::new)));
            return ps;
        }, rs -> {
            var first = new BatchPlanner.Trip(
                    new BatchPlanner.Point(rs.getDouble("pickup_lat"), rs.getDouble("pickup_lng")),
                    new BatchPlanner.Point(rs.getDouble("dropoff_lat"), rs.getDouble("dropoff_lng")));
            var second = new BatchPlanner.Trip(
                    new BatchPlanner.Point(rs.getDouble("lat2"), rs.getDouble("lng2")),
                    new BatchPlanner.Point(rs.getDouble("drop_lat2"), rs.getDouble("drop_lng2")));
            if (BatchPlanner.fits(first, second)) {
                byRider.put(rs.getString("rider_id"), new Batch(rs.getString("rider_id"), rs.getString("order_id")));
            }
        });
        return riderIds.stream().map(byRider::get).filter(Objects::nonNull).findFirst(); // Nearest first
    }

    private Set<String> findEligibleRiderIds(List<String> candidateIds) {
        if (candidateIds.isEmpty()) {
            return Set.of();
        }
        return jdbc.query(con -> {
            var ps = con.prepareStatement(
                    "SELECT id FROM rider WHERE id = ANY (?) AND enabled = TRUE AND used_slots < capacity");
            ps.setArray(1, con.createArrayOf("text", candidateIds.toArray(String[]::new)));
            return ps;
        }, rs -> {
            Set<String> set = new HashSet<>();
            while (rs.next()) {
                set.add(rs.getString(1));
            }
            return set;
        });
    }

    private Optional<String> createOfferTx(String orderId, String riderId, long observedVersion, int round, String batchedWith) {
        return tx.execute(status -> {
            // Lock order: dispatch_job -> rider
            Map<String, Object> job = jdbc.queryForMap(
                    "SELECT status, order_version FROM dispatch_job WHERE order_id = ? FOR UPDATE", orderId);
            if (!"SEARCHING".equals(job.get("status")) || ((Number) job.get("order_version")).longValue() != observedVersion) {
                return Optional.empty();
            }

            List<Map<String, Object>> riders = jdbc.queryForList(
                    "SELECT enabled, used_slots, capacity FROM rider WHERE id = ? FOR UPDATE", riderId);
            if (riders.isEmpty()) {
                return Optional.empty();
            }
            Map<String, Object> rider = riders.get(0);
            boolean enabled = Boolean.TRUE.equals(rider.get("enabled"));
            int usedSlots = ((Number) rider.get("used_slots")).intValue();
            int capacity = ((Number) rider.get("capacity")).intValue();
            if (!enabled || usedSlots >= capacity) {
                return Optional.empty();
            }
            // The first order may have been collected, cancelled or joined by another one since the search
            if (batchedWith != null && (usedSlots != 1 || jdbc.queryForList(
                    "SELECT 1 FROM assignment WHERE order_id = ? AND rider_id = ? AND status = 'ACTIVE' AND picked_up_at IS NULL",
                    batchedWith, riderId).isEmpty())) {
                return Optional.empty();
            }

            String offerId = "offer_" + UUID.randomUUID();
            jdbc.update("UPDATE rider SET used_slots = used_slots + 1, updated_at = clock_timestamp() WHERE id = ?", riderId);
            jdbc.update("""
                    INSERT INTO offer(id, order_id, rider_id, round, status, batched_with_order_id, expires_at, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'PENDING', ?, clock_timestamp() + interval '30 seconds', clock_timestamp(), clock_timestamp())
                    """, offerId, orderId, riderId, round, batchedWith);
            jdbc.update("""
                    UPDATE dispatch_job
                    SET status = 'OFFERED', next_attempt_at = NULL, lease_until = NULL, lease_owner = NULL, updated_at = clock_timestamp()
                    WHERE order_id = ?
                    """, orderId);
            audit(orderId, riderId, "OFFER_CREATED", "{\"offerId\":\"" + offerId + "\",\"round\":" + round
                    + (batchedWith != null ? ",\"batchedWith\":\"" + batchedWith + "\"" : "") + "}");
            outbox("dispatch.offer.created", orderId,
                    String.format("{\"offerId\":\"%s\",\"orderId\":\"%s\",\"riderId\":\"%s\"}", offerId, orderId, riderId));
            return Optional.of(offerId);
        });
    }

    public List<OfferView> listActiveOffersForRider(String riderId) {
        return jdbc.query("""
                SELECT o.id, o.order_id, o.expires_at, o.batched_with_order_id,
                       j.pickup_lat, j.pickup_lng, j.dropoff_lat, j.dropoff_lng
                FROM offer o JOIN dispatch_job j ON j.order_id = o.order_id
                WHERE o.rider_id = ? AND o.status = 'PENDING' AND o.expires_at > clock_timestamp()
                ORDER BY o.created_at ASC
                """, (rs, rowNum) -> new OfferView(
                rs.getString("id"),
                rs.getString("order_id"),
                rs.getTimestamp("expires_at").toInstant().toString(),
                rs.getString("batched_with_order_id"),
                place(rs, "pickup"),
                place(rs, "dropoff")
        ), riderId);
    }

    private static Place place(ResultSet rs, String prefix) throws SQLException {
        double lat = rs.getDouble(prefix + "_lat");
        double lng = rs.getDouble(prefix + "_lng");
        return rs.wasNull() ? null : new Place(lat, lng);
    }

    public AcceptResult acceptOffer(String authenticatedRiderId, String offerId) {
        Map<String, Object> lookup = jdbc.query(
                "SELECT order_id, rider_id FROM offer WHERE id = ?",
                rs -> rs.next() ? Map.<String, Object>of(
                        "order_id", rs.getString("order_id"),
                        "rider_id", rs.getString("rider_id")
                ) : null,
                offerId);
        if (lookup == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found");
        }
        String orderId = (String) lookup.get("order_id");
        String offerRiderId = (String) lookup.get("rider_id");

        AcceptResult result = tx.execute(status -> {
            // Strict lock order: dispatch_job -> offer -> rider
            Map<String, Object> job = jdbc.queryForMap(
                    "SELECT status FROM dispatch_job WHERE order_id = ? FOR UPDATE", orderId);
            Map<String, Object> offer = jdbc.queryForMap(
                    "SELECT rider_id, status, expires_at, (expires_at <= clock_timestamp()) AS expired FROM offer WHERE id = ? AND order_id = ? FOR UPDATE",
                    offerId, orderId);
            jdbc.queryForMap("SELECT id, used_slots, capacity FROM rider WHERE id = ? FOR UPDATE", offerRiderId);

            if (!offerRiderId.equals(authenticatedRiderId)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Offer belongs to another rider");
            }

            String offerStatus = (String) offer.get("status");
            String jobStatus = (String) job.get("status");

            if ("ACCEPTED".equals(offerStatus)) {
                List<Map<String, Object>> active = jdbc.queryForList(
                        "SELECT status FROM assignment WHERE offer_id = ? AND rider_id = ?", offerId, authenticatedRiderId);
                if (!active.isEmpty() && "ACTIVE".equals(active.get(0).get("status"))) {
                    return new AcceptResult(offerId, orderId, authenticatedRiderId, "ASSIGNED");
                }
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Assignment is no longer active");
            }

            // The expiry worker was faster; answer the same as when this call finds the deadline passed
            if ("EXPIRED".equals(offerStatus)) {
                throw new ResponseStatusException(HttpStatus.GONE, "Offer expired");
            }

            if (!"OFFERED".equals(jobStatus) || !"PENDING".equals(offerStatus)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Offer is no longer actionable (status=" + offerStatus + ")");
            }

            if (Boolean.TRUE.equals(offer.get("expired"))) {
                jdbc.update("UPDATE offer SET status = 'EXPIRED', updated_at = clock_timestamp() WHERE id = ?", offerId);
                jdbc.update("UPDATE rider SET used_slots = used_slots - 1, updated_at = clock_timestamp() WHERE id = ?", offerRiderId);
                jdbc.update("UPDATE dispatch_job SET status = 'SEARCHING', next_attempt_at = clock_timestamp(), updated_at = clock_timestamp() WHERE order_id = ?", orderId);
                audit(orderId, offerRiderId, "OFFER_EXPIRED_ON_ACCEPT", "{\"offerId\":\"" + offerId + "\"}");
                outbox("dispatch.offer.expired", orderId,
                        String.format("{\"offerId\":\"%s\",\"orderId\":\"%s\",\"riderId\":\"%s\"}", offerId, orderId, offerRiderId));
                // Commit the expiry before throwing 410 so the slot is released!
                return new AcceptResult(offerId, orderId, authenticatedRiderId, "__EXPIRED__");
            }

            String assignmentId = "assign_" + UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO assignment(id, order_id, rider_id, offer_id, status, created_at)
                    VALUES (?, ?, ?, ?, 'ACTIVE', clock_timestamp())
                    """, assignmentId, orderId, authenticatedRiderId, offerId);
            jdbc.update("UPDATE offer SET status = 'ACCEPTED', updated_at = clock_timestamp() WHERE id = ?", offerId);
            jdbc.update("UPDATE dispatch_job SET status = 'ASSIGNED', updated_at = clock_timestamp() WHERE order_id = ?", orderId);
            // used_slots unchanged: PENDING reservation converts to ACTIVE assignment.
            audit(orderId, authenticatedRiderId, "RIDER_ASSIGNED", "{\"offerId\":\"" + offerId + "\",\"assignmentId\":\"" + assignmentId + "\"}");
            outbox("dispatch.rider.assigned", orderId,
                    String.format("{\"assignmentId\":\"%s\",\"offerId\":\"%s\",\"orderId\":\"%s\",\"riderId\":\"%s\",\"assignedAt\":\"%s\"}",
                            assignmentId, offerId, orderId, authenticatedRiderId, Instant.now()));
            return new AcceptResult(offerId, orderId, authenticatedRiderId, "ASSIGNED");
        });
        if (result != null && "__EXPIRED__".equals(result.status())) {
            throw new ResponseStatusException(HttpStatus.GONE, "Offer expired");
        }
        return result;
    }

    public int expireDueOffers() {
        List<Map<String, Object>> due = jdbc.queryForList(
                "SELECT id, order_id, rider_id FROM offer WHERE status = 'PENDING' AND expires_at <= clock_timestamp() ORDER BY expires_at ASC LIMIT 50");
        int expiredCount = 0;
        for (Map<String, Object> row : due) {
            String offerId = (String) row.get("id");
            String orderId = (String) row.get("order_id");
            String riderId = (String) row.get("rider_id");
            Boolean expired = tx.execute(status -> {
                jdbc.queryForMap("SELECT status FROM dispatch_job WHERE order_id = ? FOR UPDATE", orderId);
                List<Map<String, Object>> offers = jdbc.queryForList(
                        "SELECT status, (expires_at <= clock_timestamp()) AS expired FROM offer WHERE id = ? AND order_id = ? FOR UPDATE",
                        offerId, orderId);
                if (offers.isEmpty() || !"PENDING".equals(offers.get(0).get("status"))
                        || !Boolean.TRUE.equals(offers.get(0).get("expired"))) {
                    return false;
                }
                jdbc.queryForMap("SELECT id FROM rider WHERE id = ? FOR UPDATE", riderId);
                jdbc.update("UPDATE offer SET status = 'EXPIRED', updated_at = clock_timestamp() WHERE id = ?", offerId);
                jdbc.update("UPDATE rider SET used_slots = used_slots - 1, updated_at = clock_timestamp() WHERE id = ?", riderId);
                jdbc.update("UPDATE dispatch_job SET status = 'SEARCHING', next_attempt_at = clock_timestamp(), updated_at = clock_timestamp() WHERE order_id = ?", orderId);
                audit(orderId, riderId, "OFFER_EXPIRED", "{\"offerId\":\"" + offerId + "\"}");
                outbox("dispatch.offer.expired", orderId,
                        String.format("{\"offerId\":\"%s\",\"orderId\":\"%s\",\"riderId\":\"%s\"}", offerId, orderId, riderId));
                return true;
            });
            if (Boolean.TRUE.equals(expired)) {
                expiredCount++;
            }
        }
        return expiredCount;
    }

    public void handleOrderCancelled(UUID eventId, String orderId, long version, String reason) {
        tx.executeWithoutResult(status -> {
            int inserted = jdbc.update(
                    "INSERT INTO inbox(consumer, event_id, received_at) VALUES ('dispatch.cancelled', ?, clock_timestamp()) ON CONFLICT DO NOTHING",
                    eventId);
            if (inserted == 0) {
                return;
            }
            jdbc.update("""
                    INSERT INTO dispatch_job(order_id, status, order_version, created_at, updated_at)
                    VALUES (?, 'CANCELLED', ?, clock_timestamp(), clock_timestamp())
                    ON CONFLICT (order_id) DO NOTHING
                    """, orderId, version);
            Map<String, Object> job = jdbc.queryForMap(
                    "SELECT status, order_version FROM dispatch_job WHERE order_id = ? FOR UPDATE", orderId);
            long curVersion = ((Number) job.get("order_version")).longValue();
            if ("CANCELLED".equals(job.get("status")) && version < curVersion) {
                return;
            }

            // Lock any pending offer or active assignment in strict order: job -> offer -> rider -> assignment
            List<Map<String, Object>> pendingOffers = jdbc.queryForList(
                    "SELECT id, rider_id FROM offer WHERE order_id = ? AND status = 'PENDING' FOR UPDATE", orderId);
            String cancelledRiderId = null;
            String cancelledAssignmentId = null;

            if (!pendingOffers.isEmpty()) {
                String offerId = (String) pendingOffers.get(0).get("id");
                String riderId = (String) pendingOffers.get(0).get("rider_id");
                jdbc.queryForMap("SELECT id FROM rider WHERE id = ? FOR UPDATE", riderId);
                int updated = jdbc.update("UPDATE offer SET status = 'CANCELLED', updated_at = clock_timestamp() WHERE id = ? AND status = 'PENDING'", offerId);
                if (updated == 1) {
                    jdbc.update("UPDATE rider SET used_slots = used_slots - 1, updated_at = clock_timestamp() WHERE id = ?", riderId);
                    cancelledRiderId = riderId;
                }
            }

            List<Map<String, Object>> activeAssignments = jdbc.queryForList(
                    "SELECT id, rider_id FROM assignment WHERE order_id = ? AND status = 'ACTIVE'", orderId);
            if (!activeAssignments.isEmpty()) {
                String assignmentId = (String) activeAssignments.get(0).get("id");
                String riderId = (String) activeAssignments.get(0).get("rider_id");
                jdbc.queryForMap("SELECT id FROM rider WHERE id = ? FOR UPDATE", riderId);
                int updated = jdbc.update(
                        "UPDATE assignment SET status = 'CANCELLED', released_at = clock_timestamp() WHERE id = ? AND status = 'ACTIVE'", assignmentId);
                if (updated == 1) {
                    jdbc.update("UPDATE rider SET used_slots = used_slots - 1, updated_at = clock_timestamp() WHERE id = ?", riderId);
                    cancelledRiderId = riderId;
                    cancelledAssignmentId = assignmentId;
                }
            }

            jdbc.update("""
                    UPDATE dispatch_job
                    SET status = 'CANCELLED', order_version = GREATEST(order_version, ?), next_attempt_at = NULL, updated_at = clock_timestamp()
                    WHERE order_id = ?
                    """, version, orderId);
            audit(orderId, cancelledRiderId, "CANCELLED", "{\"reason\":\"" + (reason != null ? reason.replace("\"", "") : "") + "\"}");
            outbox("dispatch.cancelled", orderId, String.format(
                    "{\"orderId\":\"%s\",\"assignmentId\":%s,\"riderId\":%s,\"reason\":\"%s\"}",
                    orderId,
                    cancelledAssignmentId != null ? "\"" + cancelledAssignmentId + "\"" : "null",
                    cancelledRiderId != null ? "\"" + cancelledRiderId + "\"" : "null",
                    reason != null ? reason.replace("\"", "") : "CANCELLED"));
        });
        retryWaitingOrdersNear(orderId);
    }

    /** Dispatch only needs this to know that a rider can no longer add a second pickup to the trip. */
    public void handleOrderPickedUp(String orderId) {
        jdbc.update("""
                UPDATE assignment SET picked_up_at = clock_timestamp()
                WHERE order_id = ? AND status = 'ACTIVE' AND picked_up_at IS NULL
                """, orderId);
    }

    /**
     * A slot has just been freed: let the longest-waiting nearby orders search now instead of after their
     * backoff. Runs in its own transaction and skips locked rows, so it cannot deadlock with other dispatch work.
     */
    private void retryWaitingOrdersNear(String finishedOrderId) {
        jdbc.update("""
                UPDATE dispatch_job SET next_attempt_at = clock_timestamp(), updated_at = clock_timestamp()
                WHERE order_id IN (
                    SELECT w.order_id
                    FROM dispatch_job w
                    JOIN dispatch_job f ON f.order_id = ?
                    WHERE w.status = 'SEARCHING' AND w.next_attempt_at > clock_timestamp()
                      AND abs(w.pickup_lat - f.pickup_lat) < 0.15 AND abs(w.pickup_lng - f.pickup_lng) < 0.15
                    ORDER BY w.created_at
                    LIMIT 10
                    FOR UPDATE OF w SKIP LOCKED
                )
                """, finishedOrderId);
    }

    public void handleOrderDelivered(UUID eventId, String orderId, long version) {
        tx.executeWithoutResult(status -> {
            int inserted = jdbc.update(
                    "INSERT INTO inbox(consumer, event_id, received_at) VALUES ('dispatch.delivered', ?, clock_timestamp()) ON CONFLICT DO NOTHING",
                    eventId);
            if (inserted == 0) {
                return;
            }
            jdbc.update("""
                    INSERT INTO dispatch_job(order_id, status, order_version, created_at, updated_at)
                    VALUES (?, 'COMPLETED', ?, clock_timestamp(), clock_timestamp())
                    ON CONFLICT (order_id) DO NOTHING
                    """, orderId, version);
            jdbc.queryForMap("SELECT status FROM dispatch_job WHERE order_id = ? FOR UPDATE", orderId);

            List<Map<String, Object>> activeAssignments = jdbc.queryForList(
                    "SELECT id, rider_id FROM assignment WHERE order_id = ? AND status = 'ACTIVE'", orderId);
            if (!activeAssignments.isEmpty()) {
                String assignmentId = (String) activeAssignments.get(0).get("id");
                String riderId = (String) activeAssignments.get(0).get("rider_id");
                jdbc.queryForMap("SELECT id FROM rider WHERE id = ? FOR UPDATE", riderId);
                int updated = jdbc.update(
                        "UPDATE assignment SET status = 'RELEASED', released_at = clock_timestamp() WHERE id = ? AND status = 'ACTIVE'", assignmentId);
                if (updated == 1) {
                    jdbc.update("UPDATE rider SET used_slots = used_slots - 1, updated_at = clock_timestamp() WHERE id = ?", riderId);
                    audit(orderId, riderId, "DELIVERED_RELEASED", "{\"assignmentId\":\"" + assignmentId + "\"}");
                    outbox("dispatch.rider.released", orderId,
                            String.format("{\"orderId\":\"%s\",\"riderId\":\"%s\",\"assignmentId\":\"%s\",\"releasedAt\":\"%s\"}",
                                    orderId, riderId, assignmentId, Instant.now()));
                }
            }
            jdbc.update("""
                    UPDATE dispatch_job
                    SET status = 'COMPLETED', order_version = GREATEST(order_version, ?), next_attempt_at = NULL, updated_at = clock_timestamp()
                    WHERE order_id = ?
                    """, version, orderId);
        });
        retryWaitingOrdersNear(orderId);
    }

    public Optional<AssignmentView> getActiveAssignment(String orderId) {
        return jdbc.query("""
                SELECT id, order_id, rider_id, offer_id, status
                FROM assignment
                WHERE order_id = ? AND status = 'ACTIVE'
                """, rs -> rs.next() ? Optional.of(new AssignmentView(
                rs.getString("order_id"),
                rs.getString("rider_id"),
                rs.getString("offer_id"),
                rs.getString("id"),
                rs.getString("status")
        )) : Optional.empty(), orderId);
    }

    public List<String> claimDueSearchingJobs(int limit) {
        String workerId = "worker_" + UUID.randomUUID().toString().substring(0, 8);
        return tx.execute(status -> jdbc.queryForList("""
                WITH claimed AS (
                UPDATE dispatch_job
                SET lease_until = clock_timestamp() + interval '10 seconds',
                    lease_owner = ?
                WHERE order_id IN (
                    SELECT order_id FROM dispatch_job
                    WHERE status = 'SEARCHING'
                      AND (next_attempt_at IS NULL OR next_attempt_at <= clock_timestamp())
                      AND (lease_until IS NULL OR lease_until <= clock_timestamp())
                    ORDER BY created_at ASC
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED
                )
                RETURNING order_id, created_at)
                SELECT order_id FROM claimed ORDER BY created_at -- Longest-waiting order chooses first
                """, String.class, workerId, limit));
    }

    private void audit(String orderId, String riderId, String action, String detailsJson) {
        jdbc.update("""
                INSERT INTO dispatch_audit(id, order_id, rider_id, action, details, created_at)
                VALUES (?, ?, ?, ?, ?::jsonb, clock_timestamp())
                """, "daudit_" + UUID.randomUUID(), orderId, riderId, action, detailsJson);
    }

    private void outbox(String type, String orderId, String dataJson) {
        UUID eventId = UUID.randomUUID();
        String envelope = String.format(
                "{\"eventId\":\"%s\",\"type\":\"%s\",\"occurredAt\":\"%s\",\"correlationId\":\"%s\",\"aggregateId\":\"%s\",\"aggregateVersion\":1,\"schemaVersion\":1,\"data\":%s}",
                eventId, type, Instant.now(), orderId, orderId, dataJson);
        jdbc.update("""
                INSERT INTO outbox(id, event_type, aggregate_id, aggregate_version, routing_key, payload, correlation_id, created_at, next_attempt_at)
                VALUES (?, ?, ?, 1, ?, ?::jsonb, ?, clock_timestamp(), clock_timestamp())
                """, eventId, type, orderId, type, envelope, orderId);
    }
}
