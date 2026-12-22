package com.tomato.payment.application;

import com.tomato.payment.config.ServiceTokenProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stands in for a payment provider so the web app can complete an order: it signs the webhook a real provider
 * would send and delivers it through the normal verification. No money moves, so it is off unless enabled.
 */
@Service
public class DemoCheckoutService {

    private final boolean enabled;
    private final String orderBaseUrl;
    private final ServiceTokenProvider serviceTokenProvider;
    private final SignatureVerifier signatureVerifier;
    private final WebhookService webhookService;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public DemoCheckoutService(
            @Value("${DEMO_PAYMENTS_ENABLED:false}") boolean enabled,
            @Value("${ORDER_BASE_URL:http://order:8080}") String orderBaseUrl,
            ServiceTokenProvider serviceTokenProvider,
            SignatureVerifier signatureVerifier,
            WebhookService webhookService,
            ObjectMapper objectMapper) {
        this.enabled = enabled;
        this.orderBaseUrl = orderBaseUrl;
        this.serviceTokenProvider = serviceTokenProvider;
        this.signatureVerifier = signatureVerifier;
        this.webhookService = webhookService;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(2000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public Map<String, Object> pay(String orderId, String userAuthHeader, String requestId) {
        if (!enabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Demo payments are disabled");
        }
        Map<String, Object> order = fetchOwnOrder(orderId, userAuthHeader);
        boolean payable = "PLACED".equals(order.get("status")) || "PAID".equals(order.get("payment_state"));
        if (!payable) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order can no longer be paid");
        }
        // One event per order: paying twice is a replay of the same event, not a second payment.
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order_id", orderId);
        data.put("amount", order.get("total"));
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("id", "evt_demo_" + orderId);
        event.put("type", "payment.succeeded");
        event.put("data", data);
        byte[] body = objectMapper.writeValueAsString(event).getBytes(StandardCharsets.UTF_8);
        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        String signature = HexFormat.of().formatHex(signatureVerifier.computeHmac(timestamp, body));
        return webhookService.processWebhook("t=" + timestamp + ",v1=" + signature, body, requestId);
    }

    /** Order verifies the user's token and refuses orders of other customers. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> fetchOwnOrder(String orderId, String userAuthHeader) {
        try {
            Map<String, Object> order = restClient.get()
                    .uri(orderBaseUrl + "/internal/orders/{id}/context", orderId)
                    .header("Authorization", "Bearer " + serviceTokenProvider.issueServiceToken("order:read"))
                    .header("X-User-Authorization", userAuthHeader == null ? "" : userAuthHeader)
                    .retrieve()
                    .body(Map.class);
            if (order != null) {
                return order;
            }
        } catch (HttpClientErrorException e) {
            throw new ResponseStatusException(e.getStatusCode(), "Order cannot be paid by this user");
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Order service unavailable");
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Order service unavailable");
    }
}
