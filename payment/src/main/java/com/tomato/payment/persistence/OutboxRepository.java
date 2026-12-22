package com.tomato.payment.persistence;

import com.tomato.payment.domain.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    @Query(value = """
            SELECT * FROM outbox
            WHERE published_at IS NULL AND dead_lettered_at IS NULL AND next_attempt_at <= clock_timestamp()
            ORDER BY created_at ASC
            LIMIT 25
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> findDueForPublish();
}
