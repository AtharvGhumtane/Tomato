package com.tomato.payment.persistence;

import com.tomato.payment.domain.Payment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, String> {
    Optional<Payment> findByProviderEventId(String providerEventId);
    List<Payment> findByOrderId(String orderId);
}
