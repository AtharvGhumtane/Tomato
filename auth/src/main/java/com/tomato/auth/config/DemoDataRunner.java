package com.tomato.auth.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** With DEMO_DATA_ENABLED: the view-only admin login "demo-reviewer" and two made-up applications to look at. */
@Component
public class DemoDataRunner implements ApplicationRunner {

    private final JdbcTemplate jdbc;
    private final boolean enabled;

    public DemoDataRunner(JdbcTemplate jdbc, @Value("${DEMO_DATA_ENABLED:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!enabled) {
            jdbc.update("UPDATE identity SET enabled = FALSE WHERE id = 'reviewer_demo'");
            return;
        }
        // The same public password as the other demo logins
        jdbc.update("""
                INSERT INTO identity(id, role, login, password_hash, enabled, read_only)
                SELECT 'reviewer_demo', 'ADMIN', 'demo-reviewer', password_hash, TRUE, TRUE
                FROM identity WHERE id = 'customer_demo'
                ON CONFLICT (id) DO UPDATE SET enabled = TRUE, read_only = TRUE
                """);
        // Nobody can log in to these accounts: they have no password, and Google never sends these subjects
        jdbc.update("""
                INSERT INTO account(id, email, name, google_subject) VALUES
                    ('account_sample_1', 'meera.joshi@example.com', 'Meera Joshi', 'sample-1'),
                    ('account_sample_2', 'farhan.ali@example.com', 'Farhan Ali', 'sample-2')
                ON CONFLICT DO NOTHING
                """);
        jdbc.update("""
                INSERT INTO identity(id, role, account_id) VALUES
                    ('restaurant_sample', 'RESTAURANT', 'account_sample_1'),
                    ('rider_sample', 'RIDER', 'account_sample_2')
                ON CONFLICT DO NOTHING
                """);
        jdbc.update("""
                INSERT INTO partner_application(identity_id, status, vehicle, restaurant_name, lat, lng, applied_at) VALUES
                    ('restaurant_sample', 'PENDING', NULL, 'Chembur Pav House', 19.0622, 72.8974, now() - interval '3 hours'),
                    ('rider_sample', 'PENDING', 'SCOOTER', NULL, NULL, NULL, now() - interval '1 hour')
                ON CONFLICT DO NOTHING
                """);
    }
}
