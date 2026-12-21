package com.tomato.order.application;

import com.tomato.order.domain.*;
import com.tomato.order.persistence.OrderAuditRepository;
import com.tomato.order.persistence.OrderRepository;
import com.tomato.order.persistence.OutboxRepository;
import com.tomato.order.persistence.PaymentApplicationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class PaymentApplyService {

    private final OrderRepository orderRepository;
    private final PaymentApplicationRepository paymentApplicationRepository;
    private final OrderAuditRepository orderAuditRepository;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public PaymentApplyService(
            OrderRepository orderRepository,
            PaymentApplicationRepository paymentApplicationRepository,
            OrderAuditRepository orderAuditRepository,
            OutboxRepository outboxRepository,
            ObjectMapper objectMapper) {
        this.orderRepository = orderRepository;
        this.paymentApplicationRepository = paymentApplicationRepository;
        this.orderAuditRepository = orderAuditRepository;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
    }

    public record ApplyPaymentResponse(String provider_event_id, String outcome, String order_status) {}

    @Transactional
    public ApplyPaymentResponse apply(String providerEventId, String orderId, long amount, String requestId) {
        if (amount < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment amount must be non-negative");
        }

        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

        Optional<PaymentApplication> existing = paymentApplicationRepository.findById(providerEventId);
        if (existing.isPresent()) {
            PaymentApplication pa = existing.get();
            if (!pa.getOrderId().equals(orderId) || pa.getAmount() != amount) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Provider event ID already applied with different order or amount");
            }
            return new ApplyPaymentResponse(pa.getProviderEventId(), pa.getOutcome().name(), order.getStatus().name());
        }

        PaymentApplication.Outcome outcome;
        if (amount != order.getTotal()) {
            outcome = PaymentApplication.Outcome.AMOUNT_MISMATCH;
        } else if (order.getStatus() == OrderStatus.CANCELLED) {
            outcome = PaymentApplication.Outcome.CANCELLED_REFUND_REQUIRED;
        } else if (order.getPaymentState() == PaymentState.PAID) {
            outcome = PaymentApplication.Outcome.DUPLICATE_PAYMENT_REFUND_REQUIRED;
        } else {
            order.markPaid();
            orderRepository.save(order);
            outcome = PaymentApplication.Outcome.PAID;
        }

        paymentApplicationRepository.save(new PaymentApplication(providerEventId, orderId, amount, outcome));
        orderAuditRepository.save(new OrderAudit(
                "audit_" + UUID.randomUUID(), orderId, "payment-service",
                order.getStatus().name(), order.getStatus().name(), "PAYMENT_" + outcome.name() + ":" + providerEventId));

        UUID eventId = UUID.randomUUID();
        String corrId = requestId != null && !requestId.isBlank() ? requestId : "req_" + UUID.randomUUID();
        Map<String, Object> envelope = Map.of(
                "eventId", eventId.toString(),
                "type", "order.payment.result",
                "occurredAt", Instant.now().toString(),
                "correlationId", corrId,
                "aggregateId", orderId,
                "aggregateVersion", order.getVersion(),
                "schemaVersion", 1,
                "data", Map.of(
                        "providerEventId", providerEventId,
                        "orderId", orderId,
                        "amount", amount,
                        "outcome", outcome.name(),
                        "orderStatus", order.getStatus().name()
                )
        );
        try {
            outboxRepository.save(new OutboxEvent(
                    eventId, "order.payment.result", orderId, order.getVersion(),
                    "order.payment.result", objectMapper.writeValueAsString(envelope), corrId));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize order.payment.result", e);
        }

        return new ApplyPaymentResponse(providerEventId, outcome.name(), order.getStatus().name());
    }
}
