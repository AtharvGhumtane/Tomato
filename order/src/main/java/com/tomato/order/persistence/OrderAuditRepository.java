package com.tomato.order.persistence;

import com.tomato.order.domain.OrderAudit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface OrderAuditRepository extends JpaRepository<OrderAudit, String> {

    /** When the order entered the given status. Payment audits keep the same status, so they are ignored. */
    @Query("""
            SELECT MAX(a.createdAt) FROM OrderAudit a
            WHERE a.orderId = :orderId AND a.toStatus = :status
              AND (a.fromStatus IS NULL OR a.fromStatus <> a.toStatus)
            """)
    Optional<Instant> findStatusSince(@Param("orderId") String orderId, @Param("status") String status);
}
