package com.tomato.order.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "order_audit")
public class OrderAudit {

    @Id
    private String id;

    @Column(name = "order_id", nullable = false)
    private String orderId;

    @Column(name = "actor_id", nullable = false)
    private String actorId;

    @Column(name = "from_status")
    private String fromStatus;

    @Column(name = "to_status", nullable = false)
    private String toStatus;

    private String reason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected OrderAudit() {}

    public OrderAudit(String id, String orderId, String actorId, String fromStatus, String toStatus, String reason) {
        this.id = id;
        this.orderId = orderId;
        this.actorId = actorId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.reason = reason;
        this.createdAt = Instant.now();
    }

    public String getId() { return id; }
    public String getOrderId() { return orderId; }
    public String getActorId() { return actorId; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public String getReason() { return reason; }
}
