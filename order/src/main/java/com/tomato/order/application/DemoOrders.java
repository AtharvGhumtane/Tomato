package com.tomato.order.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;

/** With DEMO_DATA_ENABLED: made-up finished orders and reviews, and a clean kitchen for the next visitor. */
@Component
@ConditionalOnProperty(name = "DEMO_DATA_ENABLED", havingValue = "true")
public class DemoOrders implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoOrders.class);
    private static final int ABANDONED_AFTER_MINUTES = 30;

    private final JdbcTemplate jdbc;
    private final StatusTransitionService transitions;

    public DemoOrders(JdbcTemplate jdbc, StatusTransitionService transitions) {
        this.jdbc = jdbc;
        this.transitions = transitions;
    }

    @Override
    public void run(ApplicationArguments args) {
        new ResourceDatabasePopulator(new ClassPathResource("demo/sample-orders.sql")).execute(jdbc.getDataSource());
    }

    /**
     * Visitors share the demo kitchens and one demo rider with two places. Without this, two people who leave
     * halfway would block the rider for everybody after them.
     */
    @Scheduled(initialDelayString = "${DEMO_CLEANUP_MS:60000}", fixedDelayString = "${DEMO_CLEANUP_MS:60000}")
    public void closeAbandonedOrders() {
        Map<String, String> abandoned = jdbc.query("""
                SELECT o.id, o.status FROM orders o JOIN restaurant r ON r.id = o.restaurant_id
                WHERE r.owner_identity_id = 'restaurant_demo' AND o.status NOT IN ('DELIVERED', 'CANCELLED')
                  AND o.updated_at < clock_timestamp() - make_interval(mins => ?)
                """, rs -> {
            Map<String, String> found = new HashMap<>();
            while (rs.next()) {
                found.put(rs.getString("id"), rs.getString("status"));
            }
            return found;
        }, ABANDONED_AFTER_MINUTES);
        abandoned.forEach((id, status) -> {
            String end = "PICKED_UP".equals(status) ? "DELIVERED" : "CANCELLED"; // Collected food cannot be cancelled
            try {
                transitions.transition(id, end, "Demo order left unfinished", "demo_cleanup", "ADMIN", null);
            } catch (ResponseStatusException e) {
                log.info("Demo order {} changed before it could be closed: {}", id, e.getReason());
            }
        });
    }
}
