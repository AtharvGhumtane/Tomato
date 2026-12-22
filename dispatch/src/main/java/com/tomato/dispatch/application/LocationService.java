package com.tomato.dispatch.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

@Service
public class LocationService {

    private static final Logger log = LoggerFactory.getLogger(LocationService.class);
    public static final String GEO_KEY = "geo:riders";
    public static final String LAST_SEEN_KEY = "rider:last_seen";
    public static final String LOC_PREFIX = "rider:loc:";
    public static final String PUBSUB_CHANNEL = "loc:updates";
    public static final long OFFLINE_MS = 60_000L;

    // Atomic Lua script: only update when incoming received_ms >= stored received_ms
    private static final DefaultRedisScript<Long> UPDATE_LOCATION_SCRIPT = new DefaultRedisScript<>("""
            local locKey = KEYS[1]
            local geoKey = KEYS[2]
            local lastSeenKey = KEYS[3]
            local riderId = ARGV[1]
            local lat = ARGV[2]
            local lng = ARGV[3]
            local receivedMs = tonumber(ARGV[4])
            local ttlMs = tonumber(ARGV[5])
            local channel = ARGV[6]
            local payload = ARGV[7]

            local stored = redis.call('HGET', locKey, 'received_ms')
            if stored and tonumber(stored) > receivedMs then
                return 0
            end

            redis.call('GEOADD', geoKey, tonumber(lng), tonumber(lat), riderId)
            redis.call('ZADD', lastSeenKey, receivedMs, riderId)
            redis.call('HSET', locKey, 'lat', lat, 'lng', lng, 'received_ms', tostring(receivedMs))
            redis.call('PEXPIRE', locKey, ttlMs)
            redis.call('PUBLISH', channel, payload)
            return 1
            """, Long.class);

    // Atomic offline reaper Lua: recheck score before removing so we never drop a newly refreshed rider
    private static final DefaultRedisScript<Long> REAP_RIDER_SCRIPT = new DefaultRedisScript<>("""
            local geoKey = KEYS[1]
            local lastSeenKey = KEYS[2]
            local locKey = KEYS[3]
            local riderId = ARGV[1]
            local cutoffMs = tonumber(ARGV[2])

            local score = redis.call('ZSCORE', lastSeenKey, riderId)
            if not score or tonumber(score) < cutoffMs then
                redis.call('ZREM', geoKey, riderId)
                redis.call('ZREM', lastSeenKey, riderId)
                redis.call('DEL', locKey)
                return 1
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public LocationService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public Instant recordLocation(String riderId, double lat, double lng) {
        long nowMs = System.currentTimeMillis();
        Instant receivedAt = Instant.ofEpochMilli(nowMs);
        String payload = String.format(Locale.US,
                "{\"riderId\":\"%s\",\"lat\":%f,\"lng\":%f,\"receivedAt\":\"%s\"}",
                riderId, lat, lng, receivedAt);
        try {
            redisTemplate.execute(
                    UPDATE_LOCATION_SCRIPT,
                    List.of(LOC_PREFIX + riderId, GEO_KEY, LAST_SEEN_KEY),
                    riderId, String.valueOf(lat), String.valueOf(lng),
                    String.valueOf(nowMs), "120000", PUBSUB_CHANNEL, payload);
            return receivedAt;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Redis unavailable");
        }
    }

    public record NearbyRider(String id, double distanceKm) {}

    /** Online riders within the radius, nearest first. */
    public List<NearbyRider> findNearbyFreshRidersByRadius(double lat, double lng, int radiusKm, Set<String> excludeRiderIds) {
        long cutoffMs = System.currentTimeMillis() - OFFLINE_MS;
        try {
            GeoResults<RedisGeoCommands.GeoLocation<String>> results = redisTemplate.opsForGeo().radius(
                    GEO_KEY,
                    new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS)),
                    RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                            .includeDistance()
                            .sortAscending()
                            .limit(500));
            if (results == null) {
                return List.of();
            }
            List<NearbyRider> found = new ArrayList<>();
            for (GeoResult<RedisGeoCommands.GeoLocation<String>> r : results) {
                String riderId = r.getContent().getName();
                if (excludeRiderIds == null || !excludeRiderIds.contains(riderId)) {
                    found.add(new NearbyRider(riderId, r.getDistance() != null ? r.getDistance().getValue() : 0.0));
                }
            }
            if (found.isEmpty()) {
                return List.of();
            }
            List<Double> lastSeen = redisTemplate.opsForZSet().score(
                    LAST_SEEN_KEY, found.stream().map(NearbyRider::id).toArray());
            List<NearbyRider> online = new ArrayList<>();
            for (int i = 0; i < found.size(); i++) {
                Double seen = lastSeen == null ? null : lastSeen.get(i);
                if (seen != null && seen.longValue() >= cutoffMs) {
                    online.add(found.get(i));
                }
            }
            online.sort(Comparator.comparingDouble(NearbyRider::distanceKm).thenComparing(NearbyRider::id));
            return online;
        } catch (Exception e) {
            log.warn("Redis GEO search failed at {}km: {}", radiusKm, e.getMessage());
            return List.of();
        }
    }

    /** Position of every rider seen within the last 60 seconds. */
    public Map<String, Point> onlineRiderPositions() {
        Set<String> ids = redisTemplate.opsForZSet().rangeByScore(
                LAST_SEEN_KEY, System.currentTimeMillis() - OFFLINE_MS, Double.POSITIVE_INFINITY);
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        String[] members = ids.toArray(String[]::new);
        List<Point> points = redisTemplate.opsForGeo().position(GEO_KEY, members);
        Map<String, Point> positions = new HashMap<>();
        for (int i = 0; points != null && i < members.length; i++) {
            if (points.get(i) != null) {
                positions.put(members[i], points.get(i));
            }
        }
        return positions;
    }

    @Scheduled(fixedDelayString = "${OFFLINE_REAPER_MS:10000}")
    public void reapOfflineRiders() {
        try {
            long cutoffMs = System.currentTimeMillis() - OFFLINE_MS;
            Set<String> stale = redisTemplate.opsForZSet().rangeByScore(LAST_SEEN_KEY, Double.NEGATIVE_INFINITY, cutoffMs);
            if (stale == null || stale.isEmpty()) {
                return;
            }
            for (String riderId : stale) {
                redisTemplate.execute(
                        REAP_RIDER_SCRIPT,
                        List.of(GEO_KEY, LAST_SEEN_KEY, LOC_PREFIX + riderId),
                        riderId, String.valueOf(cutoffMs));
            }
        } catch (Exception e) {
            log.warn("Offline reaper failed: {}", e.getMessage());
        }
    }
}
