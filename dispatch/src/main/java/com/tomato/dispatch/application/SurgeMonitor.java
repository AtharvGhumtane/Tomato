package com.tomato.dispatch.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.geo.Point;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Compares waiting orders with free rider slots per area. The map is split into cells of about 5 km; each cell
 * is judged together with its 8 neighbours, so a rider just across a border still counts.
 */
@Component
public class SurgeMonitor {

    private static final Logger log = LoggerFactory.getLogger(SurgeMonitor.class);
    private static final double CELL_DEGREES = 0.05;
    private static final int MIN_WAITING_ORDERS = 3; // One or two waiting orders are normal, not a surge

    private record Cell(int y, int x) {
        static Cell of(double lat, double lng) {
            return new Cell((int) Math.floor(lat / CELL_DEGREES), (int) Math.floor(lng / CELL_DEGREES));
        }
    }

    public record Area(double lat, double lng, int waiting_orders, int online_riders, int free_slots,
                       long oldest_wait_seconds, boolean surge) {}

    private static final class Counts {
        int waiting;
        int online;
        int free;
        long oldestWait;
    }

    private final JdbcTemplate jdbc;
    private final LocationService locationService;
    private volatile Map<Cell, Area> areas = Map.of();

    public SurgeMonitor(JdbcTemplate jdbc, LocationService locationService) {
        this.jdbc = jdbc;
        this.locationService = locationService;
    }

    @Scheduled(fixedDelayString = "${SURGE_REFRESH_MS:2000}")
    public void refresh() {
        try {
            areas = measure();
        } catch (Exception e) {
            areas = Map.of(); // Without data, dispatch falls back to its normal behaviour
            log.warn("Surge measurement failed: {}", e.getMessage());
        }
    }

    public boolean isSurge(double lat, double lng) {
        Area area = areas.get(Cell.of(lat, lng));
        return area != null && area.surge();
    }

    /** Frequent retries only help when some rider is online and may free up. */
    boolean worthFastRetry(double lat, double lng) {
        Area area = areas.get(Cell.of(lat, lng));
        return area != null && area.surge() && area.online_riders() > 0;
    }

    public List<Area> areas() {
        return areas.values().stream()
                .sorted(Comparator.comparing(Area::surge).reversed()
                        .thenComparing(Comparator.comparingInt(Area::waiting_orders).reversed()))
                .toList();
    }

    private Map<Cell, Area> measure() {
        Map<Cell, Counts> local = new HashMap<>();
        jdbc.query("""
                SELECT pickup_lat, pickup_lng, EXTRACT(EPOCH FROM clock_timestamp() - created_at)::bigint AS wait
                FROM dispatch_job
                WHERE status = 'SEARCHING' AND pickup_lat IS NOT NULL AND pickup_lng IS NOT NULL
                """, rs -> {
            Counts c = local.computeIfAbsent(Cell.of(rs.getDouble("pickup_lat"), rs.getDouble("pickup_lng")), k -> new Counts());
            c.waiting++;
            c.oldestWait = Math.max(c.oldestWait, rs.getLong("wait"));
        });

        Map<String, Point> online = locationService.onlineRiderPositions();
        Map<String, Integer> freeSlots = new HashMap<>();
        if (!online.isEmpty()) {
            jdbc.query(con -> {
                var ps = con.prepareStatement("SELECT id, capacity - used_slots AS free FROM rider WHERE id = ANY (?) AND enabled");
                ps.setArray(1, con.createArrayOf("text", online.keySet().toArray(String[]::new)));
                return ps;
            }, rs -> {
                freeSlots.put(rs.getString("id"), rs.getInt("free"));
            });
        }
        freeSlots.forEach((riderId, free) -> {
            Point p = online.get(riderId);
            Counts c = local.computeIfAbsent(Cell.of(p.getY(), p.getX()), k -> new Counts());
            c.online++;
            c.free += free;
        });

        Map<Cell, Area> result = new HashMap<>();
        for (Cell cell : local.keySet()) {
            Counts sum = new Counts();
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    Counts c = local.get(new Cell(cell.y() + dy, cell.x() + dx));
                    if (c != null) {
                        sum.waiting += c.waiting;
                        sum.online += c.online;
                        sum.free += c.free;
                        sum.oldestWait = Math.max(sum.oldestWait, c.oldestWait);
                    }
                }
            }
            result.put(cell, new Area(center(cell.y()), center(cell.x()), sum.waiting, sum.online, sum.free, sum.oldestWait,
                    sum.waiting >= MIN_WAITING_ORDERS && sum.waiting > sum.free));
        }
        return Map.copyOf(result);
    }

    private static double center(int index) {
        return Math.round((index + 0.5) * CELL_DEGREES * 1000) / 1000.0;
    }
}
