package com.tomato.auth.domain;

import java.io.Serializable;
import java.util.Objects;

public class EvalActorId implements Serializable {
    private String batchId;
    private String role;
    private int ordinal;

    public EvalActorId() {}

    public EvalActorId(String batchId, String role, int ordinal) {
        this.batchId = batchId;
        this.role = role;
        this.ordinal = ordinal;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof EvalActorId that)) return false;
        return ordinal == that.ordinal && Objects.equals(batchId, that.batchId) && Objects.equals(role, that.role);
    }

    @Override
    public int hashCode() {
        return Objects.hash(batchId, role, ordinal);
    }
}
