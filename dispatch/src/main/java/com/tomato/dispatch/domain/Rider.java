package com.tomato.dispatch.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "rider")
public class Rider {

    @Id
    private String id;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "used_slots", nullable = false)
    private int usedSlots = 0;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected Rider() {}

    public Rider(String id, int capacity, boolean enabled) {
        this.id = id;
        this.capacity = capacity;
        this.usedSlots = 0;
        this.enabled = enabled;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public String getId() { return id; }
    public int getCapacity() { return capacity; }
    public int getUsedSlots() { return usedSlots; }
    public boolean isEnabled() { return enabled; }
}
