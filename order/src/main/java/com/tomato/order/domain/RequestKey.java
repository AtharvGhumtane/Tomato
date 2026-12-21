package com.tomato.order.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;

@Entity
@Table(name = "request_key")
@IdClass(RequestKeyId.class)
public class RequestKey {

    @Id
    @Column(name = "principal_id")
    private String principalId;

    @Id
    private String key;

    @Column(name = "request_hash", nullable = false)
    private String requestHash;

    @Column(name = "order_id", nullable = false)
    private String orderId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String response;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RequestKey() {}

    public RequestKey(String principalId, String key, String requestHash, String orderId, String response) {
        this.principalId = principalId;
        this.key = key;
        this.requestHash = requestHash;
        this.orderId = orderId;
        this.response = response;
        this.createdAt = Instant.now();
    }

    public String getPrincipalId() { return principalId; }
    public String getKey() { return key; }
    public String getRequestHash() { return requestHash; }
    public String getOrderId() { return orderId; }
    public String getResponse() { return response; }
}
