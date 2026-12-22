package com.tomato.order;

import com.tomato.order.application.OrderService;
import com.tomato.order.domain.Restaurant;
import com.tomato.order.persistence.RestaurantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(properties = "OUTBOX_POLL_MS=600000")
class OrderCreationConcurrencyTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static GenericContainer<?> rabbit = new GenericContainer<>("rabbitmq:3-alpine")
            .withExposedPorts(5672)
            .withEnv("RABBITMQ_DEFAULT_USER", "test")
            .withEnv("RABBITMQ_DEFAULT_PASS", "test");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.rabbitmq.host", rabbit::getHost);
        registry.add("spring.rabbitmq.port", () -> rabbit.getMappedPort(5672));
        registry.add("spring.rabbitmq.username", () -> "test");
        registry.add("spring.rabbitmq.password", () -> "test");
    }

    @Autowired
    private OrderService orderService;

    @Autowired
    private RestaurantRepository restaurantRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetDatabase() {
        jdbc.execute("DELETE FROM menu_item; DELETE FROM inbox; DELETE FROM outbox; DELETE FROM order_audit; DELETE FROM order_item; DELETE FROM request_key; DELETE FROM payment_application; DELETE FROM orders; DELETE FROM restaurant;");
        restaurantRepository.saveAndFlush(new Restaurant(
                "restaurant_concurrency", "restaurant_owner", "Concurrent Test Restaurant", 19.076, 72.8777, true));
    }

    @Test
    void twentyConcurrentRequestsWithSameKeyCreateExactlyOneOrder() throws Exception {
        var request = new OrderService.CreateOrderRequest(
                "restaurant_concurrency",
                List.of(new OrderService.ItemInput("Meal", 2, 250)),
                new OrderService.DeliveryAddress(19.08, 72.88));

        ExecutorService workers = Executors.newFixedThreadPool(20);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<OrderService.OrderSummaryResponse>> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            int requestNumber = i;
            results.add(workers.submit(() -> {
                start.await();
                return orderService.createOrder(
                        "customer_concurrency", "CUSTOMER", "same-idempotency-key", request, "req_" + requestNumber);
            }));
        }

        start.countDown();
        List<OrderService.OrderSummaryResponse> responses = new ArrayList<>();
        try {
            for (Future<OrderService.OrderSummaryResponse> result : results) {
                responses.add(result.get(30, TimeUnit.SECONDS));
            }
        } finally {
            workers.shutdownNow();
        }

        assertEquals(1, responses.stream().map(OrderService.OrderSummaryResponse::id).distinct().count());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM request_key", Integer.class));
    }
}
