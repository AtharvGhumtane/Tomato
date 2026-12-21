package com.tomato.order.persistence;

import com.tomato.order.domain.OrderAudit;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderAuditRepository extends JpaRepository<OrderAudit, String> {
}
