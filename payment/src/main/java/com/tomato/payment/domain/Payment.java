package com.tomato.payment.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "payment")
public class Payment {

    @Id
    private String id;

    @Column(name = "provider_event_id", nullable = false, unique = true)
    private String providerEventId;

    @Column(name = "order_id", nullable = false)
    private String orderId;

    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private WebhookEvent.State state;

    @Column(name = "manual_refund_required", nullable = false)
    private boolean manualRefundRequired = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Payment() {}

    public Payment(String id, String providerEventId, String orderId, long amount, WebhookEvent.State state) {
        this.id = id;
        this.providerEventId = providerEventId;
        this.orderId = orderId;
        this.amount = amount;
        this.state = state;
        this.manualRefundRequired = false;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public String getId() { return id; }
    public String getProviderEventId() { return providerEventId; }
    public String getOrderId() { return orderId; }
    public long getAmount() { return amount; }
    public WebhookEvent.State getState() { return state; }
    public boolean isManualRefundRequired() { return manualRefundRequired; }
    public void setState(WebhookEvent.State state) {
        this.state = state;
        this.updatedAt = Instant.now();
    }
    public void flagManualRefund() {
        this.manualRefundRequired = true;
        this.updatedAt = Instant.now();
    }
}
