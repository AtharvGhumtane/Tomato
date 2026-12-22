package com.tomato.order.persistence;

import com.tomato.order.domain.Order;
import com.tomato.order.domain.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") String id);

    interface RiderCheck {
        OrderStatus getStatus();
        String getAssignedRiderId();
    }

    @Query("SELECT o.status AS status, o.assignedRiderId AS assignedRiderId FROM Order o WHERE o.id = :id")
    Optional<RiderCheck> findRiderCheck(@Param("id") String id);

    /** The customer's newest active order, or their newest finished one when nothing is active. */
    @Query(value = """
            SELECT * FROM orders WHERE customer_id = :customerId
            ORDER BY (status IN ('DELIVERED', 'CANCELLED')), created_at DESC
            LIMIT 1
            """, nativeQuery = true)
    Optional<Order> findMostRelevantForCustomer(@Param("customerId") String customerId);
}
