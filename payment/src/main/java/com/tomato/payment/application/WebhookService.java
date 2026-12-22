package com.tomato.payment.application;

import com.tomato.payment.config.ServiceTokenProvider;
import com.tomato.payment.domain.OutboxEvent;
import com.tomato.payment.domain.Payment;
import com.tomato.payment.domain.WebhookEvent;
import com.tomato.payment.persistence.OutboxRepository;
import com.tomato.payment.persistence.PaymentRepository;
import com.tomato.payment.persistence.WebhookEventRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Service
public class WebhookService {

    private final SignatureVerifier signatureVerifier;
    private final WebhookEventRepository webhookEventRepository;
    private final PaymentRepository paymentRepository;
    private final OutboxRepository outboxRepository;
    private final ServiceTokenProvider serviceTokenProvider;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final JdbcTemplate jdbcTemplate;
    private final String orderBaseUrl;
    private final TransactionTemplate transactionTemplate;

    public WebhookService(
            SignatureVerifier signatureVerifier,
            WebhookEventRepository webhookEventRepository,
            PaymentRepository paymentRepository,
            OutboxRepository outboxRepository,
            ServiceTokenProvider serviceTokenProvider,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            JdbcTemplate jdbcTemplate,
            @Value("${ORDER_BASE_URL:http://order:8080}") String orderBaseUrl) {
        this.jdbcTemplate = jdbcTemplate;
        this.orderBaseUrl = orderBaseUrl;
        this.signatureVerifier = signatureVerifier;
        this.webhookEventRepository = webhookEventRepository;
        this.paymentRepository = paymentRepository;
        this.outboxRepository = outboxRepository;
        this.serviceTokenProvider = serviceTokenProvider;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(2000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public Map<String, Object> processWebhook(String signatureHeader, byte[] rawBody, String requestId) {
        if (rawBody == null || rawBody.length == 0 || rawBody.length > 65536) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook payload size");
        }
        if (!signatureVerifier.verify(signatureHeader, rawBody)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook signature or timestamp");
        }

        String bodyStr = new String(rawBody, StandardCharsets.UTF_8);
        JsonNode root;
        try {
            root = objectMapper.readTree(bodyStr);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed webhook JSON");
        }

        String providerEventId = root.path("id").asText("");
        String eventType = root.path("type").asText("");
        JsonNode data = root.path("data");
        String orderId = data.path("order_id").asText("");
        if (providerEventId.isBlank() || !"payment.succeeded".equals(eventType) || orderId.isBlank()
                || !data.path("amount").isIntegralNumber() || data.path("amount").asLong() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported or invalid webhook event");
        }
        long amount = data.path("amount").asLong();
        String bodyHash = sha256(rawBody);
        String corrId = requestId != null && !requestId.isBlank() ? requestId : "req_" + UUID.randomUUID();

        recordInitial(providerEventId, bodyHash, orderId, amount, eventType, corrId);

        String outcome = callOrderApply(providerEventId, orderId, amount, corrId);
        finalizeResult(providerEventId, outcome);

        if ("AMOUNT_MISMATCH".equals(outcome)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Webhook amount does not match order total");
        }
        return Map.of("status", "APPLIED");
    }

    private void recordInitial(String providerEventId, String bodyHash, String orderId,
                               long amount, String eventType, String corrId) {
        transactionTemplate.executeWithoutResult(status -> {
            // A concurrent replay blocks here until the first delivery commits, then sees the conflict.
            int inserted = jdbcTemplate.update("""
                    INSERT INTO webhook_event(provider_event_id, body_hash, order_id, amount, event_type, state)
                    VALUES (?, ?, ?, ?, ?, 'PENDING_APPLY')
                    ON CONFLICT (provider_event_id) DO NOTHING
                    """, providerEventId, bodyHash, orderId, amount, eventType);
            if (inserted == 0) {
                String storedHash = jdbcTemplate.queryForObject(
                        "SELECT body_hash FROM webhook_event WHERE provider_event_id = ?", String.class, providerEventId);
                if (!bodyHash.equals(storedHash)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Webhook event ID reused with altered body");
                }
                return;
            }

            paymentRepository.save(new Payment(
                    "pay_" + UUID.randomUUID(), providerEventId, orderId, amount, WebhookEvent.State.PENDING_APPLY));

            UUID outboxId = UUID.randomUUID();
            Map<String, Object> envelope = Map.of(
                    "eventId", outboxId.toString(),
                    "type", "payment.apply.requested",
                    "occurredAt", Instant.now().toString(),
                    "correlationId", corrId,
                    "aggregateId", orderId,
                    "aggregateVersion", 1,
                    "schemaVersion", 1,
                    "data", Map.of(
                            "providerEventId", providerEventId,
                            "orderId", orderId,
                            "amount", amount
                    )
            );
            try {
                outboxRepository.save(new OutboxEvent(
                        outboxId, "payment.apply.requested", orderId, 1L,
                        "payment.apply.requested", objectMapper.writeValueAsString(envelope), corrId));
            } catch (Exception e) {
                throw new IllegalStateException("Failed to serialize outbox event", e);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private String callOrderApply(String providerEventId, String orderId, long amount, String corrId) {
        try {
            String token = serviceTokenProvider.issueServiceToken("payment:apply");
            Map<String, Object> resp = restClient.post()
                    .uri(orderBaseUrl + "/internal/payments/apply")
                    .header("Authorization", "Bearer " + token)
                    .header("X-Request-Id", corrId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "provider_event_id", providerEventId,
                            "order_id", orderId,
                            "amount", amount
                    ))
                    .retrieve()
                    .body(Map.class);
            if (resp == null || !resp.containsKey("outcome")) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Invalid response from Order service");
            }
            return String.valueOf(resp.get("outcome"));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (HttpClientErrorException.NotFound e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found for payment");
        } catch (HttpClientErrorException.Conflict e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment event conflicts with one already applied");
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Order service unavailable during payment apply");
        }
    }

    private void finalizeResult(String providerEventId, String outcome) {
        transactionTemplate.executeWithoutResult(status -> {
            WebhookEvent.State state = switch (outcome) {
                case "PAID" -> WebhookEvent.State.SUCCEEDED;
                case "CANCELLED_REFUND_REQUIRED", "DUPLICATE_PAYMENT_REFUND_REQUIRED" -> WebhookEvent.State.CANCELLED_REFUND_REQUIRED;
                case "AMOUNT_MISMATCH" -> WebhookEvent.State.AMOUNT_MISMATCH;
                default -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unexpected payment outcome: " + outcome);
            };

            webhookEventRepository.findById(providerEventId).ifPresent(we -> {
                we.setState(state);
                webhookEventRepository.save(we);
            });
            paymentRepository.findByProviderEventId(providerEventId).ifPresent(p -> {
                p.setState(state);
                if (state == WebhookEvent.State.CANCELLED_REFUND_REQUIRED) {
                    p.flagManualRefund();
                }
                paymentRepository.save(p);
            });
        });
    }

    private String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
