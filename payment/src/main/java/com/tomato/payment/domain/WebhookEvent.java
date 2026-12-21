package com.tomato.payment.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "webhook_event")
public class WebhookEvent {

    public enum State {
        PENDING_APPLY,
        SUCCEEDED,
        CANCELLED_REFUND_REQUIRED,
        AMOUNT_MISMATCH
    }

    @Id
    @Column(name = "provider_event_id")
    private String providerEventId;

    @Column(name = "body_hash", nullable = false)
    private String bodyHash;

    @Column(name = "order_id", nullable = false)
    private String orderId;

    @Column(nullable = false)
    private long amount;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private State state;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected WebhookEvent() {}

    public WebhookEvent(String providerEventId, String bodyHash, String orderId, long amount, String eventType, State state) {
        this.providerEventId = providerEventId;
        this.bodyHash = bodyHash;
        this.orderId = orderId;
        this.amount = amount;
        this.eventType = eventType;
        this.state = state;
        this.receivedAt = Instant.now();
        this.updatedAt = this.receivedAt;
    }

    public String getProviderEventId() { return providerEventId; }
    public String getBodyHash() { return bodyHash; }
    public String getOrderId() { return orderId; }
    public long getAmount() { return amount; }
    public String getEventType() { return eventType; }
    public State getState() { return state; }
    public void setState(State state) {
        this.state = state;
        this.updatedAt = Instant.now();
    }
}
