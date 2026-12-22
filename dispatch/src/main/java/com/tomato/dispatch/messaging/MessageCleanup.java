package com.tomato.dispatch.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Removes message records that can no longer matter: redelivery happens within minutes, not days. */
@Component
public class MessageCleanup {

    private static final Logger log = LoggerFactory.getLogger(MessageCleanup.class);
    private static final int RETENTION_DAYS = 7;
    private static final int BATCH_SIZE = 5000; // Short transactions, so normal traffic is not held up

    private final JdbcTemplate jdbc;

    public MessageCleanup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(initialDelayString = "${CLEANUP_INITIAL_DELAY_MS:300000}", fixedDelayString = "${CLEANUP_INTERVAL_MS:3600000}")
    public void deleteOldMessages() {
        deleteInBatches("inbox", "received_at");
        // Unsent and dead-lettered events have no published_at and are kept
        deleteInBatches("outbox", "published_at");
    }

    private void deleteInBatches(String table, String timeColumn) {
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.update("DELETE FROM " + table + " WHERE ctid = ANY (ARRAY(SELECT ctid FROM " + table
                    + " WHERE " + timeColumn + " < clock_timestamp() - make_interval(days => ?) LIMIT ?))",
                    RETENTION_DAYS, BATCH_SIZE);
            total += deleted;
        } while (deleted == BATCH_SIZE);
        if (total > 0) {
            log.info("Deleted {} old rows from {}", total, table);
        }
    }
}
