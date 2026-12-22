package com.tomato.order.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox")
public class OutboxEvent {

    @Id
    private UUID id;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column(name = "aggregate_id", nullable = false)
    private String aggregateId;

    @Column(name = "aggregate_version")
    private Long aggregateVersion;

    @Column(name = "routing_key", nullable = false)
    private String routingKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Column(name = "correlation_id", nullable = false)
    private String correlationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "dead_lettered_at")
    private Instant deadLetteredAt;

    @Column(nullable = false)
    private int attempts = 0;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error")
    private String lastError;

    protected OutboxEvent() {}

    public OutboxEvent(UUID id, String eventType, String aggregateId, Long aggregateVersion,
                       String routingKey, String payload, String correlationId) {
        this.id = id;
        this.eventType = eventType;
        this.aggregateId = aggregateId;
        this.aggregateVersion = aggregateVersion;
        this.routingKey = routingKey;
        this.payload = payload;
        this.correlationId = correlationId;
        this.createdAt = Instant.now();
        this.nextAttemptAt = this.createdAt;
    }

    public UUID getId() { return id; }
    public String getEventType() { return eventType; }
    public String getAggregateId() { return aggregateId; }
    public Long getAggregateVersion() { return aggregateVersion; }
    public String getRoutingKey() { return routingKey; }
    public String getPayload() { return payload; }
    public String getCorrelationId() { return correlationId; }
    public int getAttempts() { return attempts; }
    public void markPublished() { this.publishedAt = Instant.now(); }
    public void markDeadLettered() { this.deadLetteredAt = Instant.now(); }
    public void markFailed(String error, Instant nextAttempt) {
        this.attempts += 1;
        this.lastError = error != null && error.length() > 500 ? error.substring(0, 500) : error;
        this.nextAttemptAt = nextAttempt;
    }
}
