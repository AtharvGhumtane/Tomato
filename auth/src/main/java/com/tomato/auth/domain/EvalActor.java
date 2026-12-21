package com.tomato.auth.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "eval_actor")
@IdClass(EvalActorId.class)
public class EvalActor {

    @Id
    @Column(name = "batch_id")
    private String batchId;

    @Id
    private String role;

    @Id
    private int ordinal;

    @Column(name = "identity_id", nullable = false, unique = true)
    private String identityId;

    @Column(nullable = false)
    private boolean provisioned = false;

    protected EvalActor() {}

    public EvalActor(String batchId, String role, int ordinal, String identityId, boolean provisioned) {
        this.batchId = batchId;
        this.role = role;
        this.ordinal = ordinal;
        this.identityId = identityId;
        this.provisioned = provisioned;
    }

    public String getBatchId() { return batchId; }
    public String getRole() { return role; }
    public int getOrdinal() { return ordinal; }
    public String getIdentityId() { return identityId; }
    public boolean isProvisioned() { return provisioned; }
    public void setProvisioned(boolean provisioned) { this.provisioned = provisioned; }
}
