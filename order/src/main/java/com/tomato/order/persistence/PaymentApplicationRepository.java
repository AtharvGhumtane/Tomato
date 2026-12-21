package com.tomato.order.persistence;

import com.tomato.order.domain.PaymentApplication;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentApplicationRepository extends JpaRepository<PaymentApplication, String> {
}
