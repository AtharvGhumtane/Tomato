package com.tomato.dispatch.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Compares every rider's used_slots counter with their real pending offers and active assignments. All of them
 * change in one transaction and are read by one statement, so any difference is a real fault. It only reports:
 * changing the counter automatically could hide a bug or allow a rider to be over-assigned.
 */
@Component
public class SlotAudit {

    private static final Logger log = LoggerFactory.getLogger(SlotAudit.class);

    public record Mismatch(String riderId, int usedSlots, int actual) {}

    private final JdbcTemplate jdbc;
    private volatile List<Mismatch> lastReported = List.of();

    public SlotAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(initialDelayString = "${SLOT_AUDIT_INITIAL_DELAY_MS:30000}", fixedDelayString = "${SLOT_AUDIT_MS:60000}")
    public void check() {
        List<Mismatch> mismatches = findMismatches();
        if (mismatches.equals(lastReported)) {
            return; // Report changes only, not the same fault every minute
        }
        lastReported = mismatches;
        if (mismatches.isEmpty()) {
            log.info("SLOT_MISMATCH resolved: all rider slot counters are correct again");
        } else {
            log.error("SLOT_MISMATCH: {} rider(s) have a wrong used_slots counter: {}", mismatches.size(),
                    mismatches.stream().limit(20).toList());
        }
    }

    public List<Mismatch> findMismatches() {
        return jdbc.query("""
                SELECT r.id, r.used_slots, COALESCE(o.n, 0) + COALESCE(a.n, 0) AS actual
                FROM rider r
                LEFT JOIN (SELECT rider_id, count(*) AS n FROM offer WHERE status = 'PENDING' GROUP BY rider_id) o ON o.rider_id = r.id
                LEFT JOIN (SELECT rider_id, count(*) AS n FROM assignment WHERE status = 'ACTIVE' GROUP BY rider_id) a ON a.rider_id = r.id
                WHERE r.used_slots <> COALESCE(o.n, 0) + COALESCE(a.n, 0)
                ORDER BY r.id
                """, (rs, i) -> new Mismatch(rs.getString("id"), rs.getInt("used_slots"), rs.getInt("actual")));
    }
}
