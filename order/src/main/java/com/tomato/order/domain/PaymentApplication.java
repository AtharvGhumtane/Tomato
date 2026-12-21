package com.tomato.order.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "payment_application")
public class PaymentApplication {

    public enum Outcome {
        PAID,
        CANCELLED_REFUND_REQUIRED,
        DUPLICATE_PAYMENT_REFUND_REQUIRED,
        AMOUNT_MISMATCH
    }

    @Id
    @Column(name = "provider_event_id")
    private String providerEventId;

    @Column(name = "order_id", nullable = false)
    private String orderId;

    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Outcome outcome;

    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;

    protected PaymentApplication() {}

    public PaymentApplication(String providerEventId, String orderId, long amount, Outcome outcome) {
        this.providerEventId = providerEventId;
        this.orderId = orderId;
        this.amount = amount;
        this.outcome = outcome;
        this.processedAt = Instant.now();
    }

    public String getProviderEventId() { return providerEventId; }
    public String getOrderId() { return orderId; }
    public long getAmount() { return amount; }
    public Outcome getOutcome() { return outcome; }
    public Instant getProcessedAt() { return processedAt; }
}
