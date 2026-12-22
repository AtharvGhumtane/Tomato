package com.tomato.auth.persistence;

import com.tomato.auth.domain.PartnerApplication;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface PartnerApplicationRepository extends JpaRepository<PartnerApplication, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM PartnerApplication a WHERE a.identityId = :identityId")
    Optional<PartnerApplication> findForUpdate(String identityId);
}
