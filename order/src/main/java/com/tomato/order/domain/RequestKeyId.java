package com.tomato.order.domain;

import java.io.Serializable;
import java.util.Objects;

public class RequestKeyId implements Serializable {
    private String principalId;
    private String key;

    public RequestKeyId() {}

    public RequestKeyId(String principalId, String key) {
        this.principalId = principalId;
        this.key = key;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RequestKeyId that)) return false;
        return Objects.equals(principalId, that.principalId) && Objects.equals(key, that.key);
    }

    @Override
    public int hashCode() {
        return Objects.hash(principalId, key);
    }
}
