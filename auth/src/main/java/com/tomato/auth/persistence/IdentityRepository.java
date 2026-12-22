package com.tomato.auth.persistence;

import com.tomato.auth.domain.Identity;
import com.tomato.auth.domain.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface IdentityRepository extends JpaRepository<Identity, String> {
    Optional<Identity> findByLogin(String login);
    List<Identity> findByAccountIdOrderByCreatedAt(String accountId);
    Optional<Identity> findByAccountIdAndRole(String accountId, Role role);
}
