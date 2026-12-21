package com.tomato.auth.persistence;

import com.tomato.auth.domain.Identity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface IdentityRepository extends JpaRepository<Identity, String> {
    Optional<Identity> findByLogin(String login);
}
