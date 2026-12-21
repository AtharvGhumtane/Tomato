package com.tomato.auth.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "identity")
public class Identity {

    @Id
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(unique = true)
    private String login;

    @Column(name = "password_hash")
    private String passwordHash;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Identity() {}

    public Identity(String id, Role role, String login, String passwordHash, boolean enabled) {
        this.id = id;
        this.role = role;
        this.login = login;
        this.passwordHash = passwordHash;
        this.enabled = enabled;
        this.createdAt = Instant.now();
    }

    public String getId() { return id; }
    public Role getRole() { return role; }
    public String getLogin() { return login; }
    public String getPasswordHash() { return passwordHash; }
    public boolean isEnabled() { return enabled; }
    public Instant getCreatedAt() { return createdAt; }
}
