package com.tomato.tracking.application;

import com.tomato.tracking.config.ServiceTokenProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class TrackingService {

    private static final long STALE_THRESHOLD_MS = 60_000L;

    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redisTemplate;
    private final EtaEstimator etaEstimator;
    private final ServiceTokenProvider serviceTokenProvider;
    private final RestClient restClient;

    public TrackingService(
            JdbcTemplate jdbc,
            StringRedisTemplate redisTemplate,
            EtaEstimator etaEstimator,
            ServiceTokenProvider serviceTokenProvider) {
        this.jdbc = jdbc;
        this.redisTemplate = redisTemplate;
        this.etaEstimator = etaEstimator;
        this.serviceTokenProvider = serviceTokenProvider;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(2000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public record RiderLocation(double lat, double lng, String received_at) {}

    public record TrackingSnapshot(
            String order_id,
            String status,
            RiderLocation rider_location,
            Integer eta_minutes,
            boolean eta_estimated,
            boolean stale,
            String as_of) {}

    @SuppressWarnings("unchecked")
    public Map<String, Object> authorizeOrderContext(String orderId, String userAuthHeader) {
        try {
            String serviceToken = serviceTokenProvider.issueServiceToken("order:read");
            return restClient.get()
                    .uri("http://order:8080/internal/orders/{id}/context", orderId)
                    .header("Authorization", "Bearer " + serviceToken)
                    .header("X-User-Authorization", userAuthHeader)
                    .retrieve()
                    .body(Map.class);
        } catch (HttpClientErrorException e) {
            throw new ResponseStatusException(e.getStatusCode(), e.getStatusText());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Order service unavailable for tracking auth");
        }
    }

    @SuppressWarnings("unchecked")
    public TrackingSnapshot getAuthorizedSnapshot(String orderId, String userAuthHeader) {
        Map<String, Object> ctx = authorizeOrderContext(orderId, userAuthHeader);
        if (ctx == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        }

        String status = String.valueOf(ctx.get("status"));
        Map<String, Object> pickup = (Map<String, Object>) ctx.get("pickup");
        Map<String, Object> dropoff = (Map<String, Object>) ctx.get("dropoff");
        String customerId = String.valueOf(ctx.get("customer_id"));
        long version = ctx.get("version") instanceof Number n ? n.longValue() : 1L;
        String riderId = ctx.get("assigned_rider_id") != null ? String.valueOf(ctx.get("assigned_rider_id")) : "";

        // Fallback to local projection or Dispatch if rider_id not yet synced
        if (riderId.isBlank()) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT rider_id FROM tracking_order WHERE order_id = ?", orderId);
            if (!rows.isEmpty() && rows.get(0).get("rider_id") != null) {
                riderId = String.valueOf(rows.get(0).get("rider_id"));
            }
        }
        if (riderId.isBlank() && ("READY".equals(status) || "PICKED_UP".equals(status))) {
            riderId = fetchAssignedRiderFromDispatch(orderId);
        }

        // Upsert tracking projection
        jdbc.update("""
                INSERT INTO tracking_order(order_id, customer_id, status, order_version, rider_id,
                                           pickup_lat, pickup_lng, dropoff_lat, dropoff_lng, updated_at)
                VALUES (?, ?, ?, ?, NULLIF(?, ''), ?, ?, ?, ?, clock_timestamp())
                ON CONFLICT (order_id) DO UPDATE SET
                    customer_id = COALESCE(tracking_order.customer_id, EXCLUDED.customer_id),
                    pickup_lat = COALESCE(tracking_order.pickup_lat, EXCLUDED.pickup_lat),
                    pickup_lng = COALESCE(tracking_order.pickup_lng, EXCLUDED.pickup_lng),
                    dropoff_lat = COALESCE(tracking_order.dropoff_lat, EXCLUDED.dropoff_lat),
                    dropoff_lng = COALESCE(tracking_order.dropoff_lng, EXCLUDED.dropoff_lng),
                    status = CASE WHEN EXCLUDED.order_version >= tracking_order.order_version THEN EXCLUDED.status ELSE tracking_order.status END,
                    order_version = GREATEST(tracking_order.order_version, EXCLUDED.order_version),
                    rider_id = COALESCE(NULLIF(?, ''), tracking_order.rider_id),
                    updated_at = clock_timestamp()
                """, orderId, customerId, status, version, riderId,
                coordinate(pickup, "lat"), coordinate(pickup, "lng"),
                coordinate(dropoff, "lat"), coordinate(dropoff, "lng"), riderId);

        return buildSnapshotFromProjection(orderId);
    }

    private static Double coordinate(Map<String, Object> point, String axis) {
        return point != null && point.get(axis) instanceof Number n ? n.doubleValue() : null;
    }

    public TrackingSnapshot buildSnapshotFromProjection(String orderId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT status, rider_id, pickup_lat, pickup_lng, dropoff_lat, dropoff_lng FROM tracking_order WHERE order_id = ?", orderId);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        return buildSnapshot(
                orderId,
                (String) row.get("status"),
                (String) row.get("rider_id"),
                (Double) row.get("pickup_lat"),
                (Double) row.get("pickup_lng"),
                (Double) row.get("dropoff_lat"),
                (Double) row.get("dropoff_lng"));
    }

    private TrackingSnapshot buildSnapshot(String orderId, String status, String riderId,
                                           Double pickupLat, Double pickupLng, Double dropLat, Double dropLng) {
        Instant now = Instant.now();
        if (riderId == null || riderId.isBlank() || "DELIVERED".equals(status) || "CANCELLED".equals(status)) {
            return new TrackingSnapshot(orderId, status, null, null, true, false, now.toString());
        }

        try {
            Map<Object, Object> hash = redisTemplate.opsForHash().entries("rider:loc:" + riderId);
            if (hash == null || hash.isEmpty()) {
                return new TrackingSnapshot(orderId, status, null, null, true, true, now.toString());
            }
            double lat = Double.parseDouble(String.valueOf(hash.get("lat")));
            double lng = Double.parseDouble(String.valueOf(hash.get("lng")));
            long receivedMs = Long.parseLong(String.valueOf(hash.get("received_ms")));
            boolean stale = (System.currentTimeMillis() - receivedMs) > STALE_THRESHOLD_MS;
            if (stale) {
                return new TrackingSnapshot(orderId, status, null, null, true, true, now.toString());
            }
            Integer eta = etaEstimator.estimateMinutes(status, lat, lng, pickupLat, pickupLng, dropLat, dropLng);
            RiderLocation loc = new RiderLocation(lat, lng, Instant.ofEpochMilli(receivedMs).toString());
            return new TrackingSnapshot(orderId, status, loc, eta, true, false, now.toString());
        } catch (Exception e) {
            return new TrackingSnapshot(orderId, status, null, null, true, true, now.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private String fetchAssignedRiderFromDispatch(String orderId) {
        try {
            String token = serviceTokenProvider.issueServiceToken("assignment:read");
            Map<String, Object> resp = restClient.get()
                    .uri("http://dispatch:8080/internal/orders/{id}/assignment", orderId)
                    .header("Authorization", "Bearer " + token)
                    .retrieve()
                    .body(Map.class);
            return resp != null && resp.get("rider_id") != null ? String.valueOf(resp.get("rider_id")) : "";
        } catch (Exception e) {
            return "";
        }
    }
}
