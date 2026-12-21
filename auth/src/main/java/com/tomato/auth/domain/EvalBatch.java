package com.tomato.auth.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;

@Entity
@Table(name = "eval_batch")
public class EvalBatch {

    public enum Status {
        RUNNING, COMPLETE, FAILED
    }

    @Id
    private String id;

    @Column(name = "request_key", unique = true)
    private String requestKey;

    @Column(name = "request_hash", nullable = false)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String request;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_ids", columnDefinition = "jsonb")
    private String responseIds;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected EvalBatch() {}

    public EvalBatch(String id, String requestKey, String requestHash, Status status, String request) {
        this.id = id;
        this.requestKey = requestKey;
        this.requestHash = requestHash;
        this.status = status;
        this.request = request;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public String getId() { return id; }
    public String getRequestKey() { return requestKey; }
    public String getRequestHash() { return requestHash; }
    public Status getStatus() { return status; }
    public String getRequest() { return request; }
    public String getResponseIds() { return responseIds; }
    public void setStatus(Status status) { this.status = status; this.updatedAt = Instant.now(); }
    public void setResponseIds(String responseIds) { this.responseIds = responseIds; this.updatedAt = Instant.now(); }
}
