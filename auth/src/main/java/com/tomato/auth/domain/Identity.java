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

    @Column(name = "read_only", nullable = false)
    private boolean readOnly;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "account_id")
    private String accountId;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    protected Identity() {}

    public Identity(String id, Role role, String login, String passwordHash, boolean enabled) {
        this.id = id;
        this.role = role;
        this.login = login;
        this.passwordHash = passwordHash;
        this.enabled = enabled;
        this.createdAt = Instant.now();
    }

    /** One role of a signed-up account. It logs in with the account's email, so it has no login of its own. */
    public static Identity ofAccount(String id, Role role, String accountId) {
        Identity identity = new Identity(id, role, null, null, true);
        identity.accountId = accountId;
        return identity;
    }

    public String getId() { return id; }
    public Role getRole() { return role; }
    public String getLogin() { return login; }
    public String getPasswordHash() { return passwordHash; }
    public boolean isEnabled() { return enabled; }
    public boolean isReadOnly() { return readOnly; }
    public Instant getCreatedAt() { return createdAt; }
    public String getAccountId() { return accountId; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public void markUsed() { this.lastUsedAt = Instant.now(); }
}
