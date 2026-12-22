package com.tomato.payment;

import com.sun.net.httpserver.HttpServer;
import com.tomato.payment.application.DemoCheckoutService;
import com.tomato.payment.application.SignatureVerifier;
import com.tomato.payment.application.WebhookService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(properties = {
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "OUTBOX_POLL_MS=600000",
        "PAYMENT_WEBHOOK_SECRET=test_secret",
        "DEMO_PAYMENTS_ENABLED=true"
})
class WebhookReplayTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        // Stand-in for the Order service: knows every order except order_missing.
        HttpServer orderStub = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        orderStub.createContext("/internal/payments/apply", exchange -> {
            boolean missing = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).contains("order_missing");
            byte[] body = (missing ? "{}" : "{\"outcome\":\"PAID\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(missing ? 404 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        orderStub.createContext("/internal/orders/", exchange -> {
            boolean own = "Bearer owner".equals(exchange.getRequestHeaders().getFirst("X-User-Authorization"));
            boolean cancelled = exchange.getRequestURI().getPath().contains("cancelled");
            byte[] body = (own ? "{\"status\":\"" + (cancelled ? "CANCELLED" : "PLACED")
                    + "\",\"payment_state\":\"UNPAID\",\"total\":250}" : "{}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(own ? 200 : 403, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        orderStub.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        }));
        orderStub.start();
        r.add("ORDER_BASE_URL", () -> "http://localhost:" + orderStub.getAddress().getPort());
    }

    @Autowired
    private WebhookService webhookService;

    @Autowired
    private SignatureVerifier signatureVerifier;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void simultaneousReplaysAllSucceedAndRecordOnePayment() throws Exception {
        int replays = 6;
        ExecutorService pool = Executors.newFixedThreadPool(replays);
        try {
            for (int event = 0; event < 10; event++) {
                String eventId = "evt_" + event;
                CyclicBarrier barrier = new CyclicBarrier(replays);
                List<Future<Object>> results = new ArrayList<>();
                for (int i = 0; i < replays; i++) {
                    results.add(pool.submit(() -> {
                        barrier.await();
                        return deliver(eventId, "order_1", 5).get("status");
                    }));
                }
                for (Future<Object> result : results) {
                    assertEquals("APPLIED", result.get(20, TimeUnit.SECONDS));
                }
            }
        } finally {
            pool.shutdownNow();
        }
        for (String table : List.of("webhook_event", "payment", "outbox")) {
            assertEquals(10, jdbc.queryForObject("SELECT count(*) FROM " + table
                    + (table.equals("outbox") ? " WHERE aggregate_id" : " WHERE order_id") + " = 'order_1'", Integer.class), table);
        }
    }

    @Test
    void reusedEventIdWithDifferentBodyIsRejected() {
        deliver("evt_altered", "order_2", 5);
        assertStatus(HttpStatus.CONFLICT, () -> deliver("evt_altered", "order_2", 6));
    }

    @Test
    void unknownOrderIsNotFoundRatherThanUnavailable() {
        assertStatus(HttpStatus.NOT_FOUND, () -> deliver("evt_missing", "order_missing", 5));
    }

    @Test
    void demoCheckoutPaysOwnOpenOrderOnce() {
        assertEquals("APPLIED", demoCheckoutService.pay("order_demo", "Bearer owner", null).get("status"));
        assertEquals("APPLIED", demoCheckoutService.pay("order_demo", "Bearer owner", null).get("status"));
        assertEquals(List.of(250L), jdbc.queryForList("SELECT amount FROM payment WHERE order_id = 'order_demo'", Long.class));
        assertStatus(HttpStatus.FORBIDDEN, () -> demoCheckoutService.pay("order_demo", "Bearer other", null));
        assertStatus(HttpStatus.CONFLICT, () -> demoCheckoutService.pay("order_cancelled", "Bearer owner", null));
    }

    @Autowired
    private DemoCheckoutService demoCheckoutService;

    private void assertStatus(HttpStatus expected, Runnable call) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, call::run).getStatusCode());
    }

    private java.util.Map<String, Object> deliver(String eventId, String orderId, long amount) {
        byte[] body = ("{\"id\":\"" + eventId + "\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\""
                + orderId + "\",\"amount\":" + amount + "}}").getBytes(StandardCharsets.UTF_8);
        String t = String.valueOf(Instant.now().getEpochSecond());
        String signature = HexFormat.of().formatHex(signatureVerifier.computeHmac(t, body));
        return webhookService.processWebhook("t=" + t + ",v1=" + signature, body, null);
    }
}
