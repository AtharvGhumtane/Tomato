package com.tomato.gateway;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class RateLimitFilterTest {

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    private final List<LettuceConnectionFactory> factories = new ArrayList<>();

    @AfterEach
    void close() {
        factories.forEach(LettuceConnectionFactory::destroy);
    }

    @Test
    void eachUserHasTheirOwnBucket() {
        RateLimitFilter filter = filter(redis.getHost(), redis.getMappedPort(6379), false);
        for (int i = 0; i < RateLimitFilter.SUPPORT.burst(); i++) {
            assertNull(send(filter, "/api/support/ask", "alice", "10.0.0.1", null).getResponse().getStatusCode());
        }
        MockServerWebExchange blocked = send(filter, "/api/support/ask", "alice", "10.0.0.1", null);
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, blocked.getResponse().getStatusCode());
        assertTrue(Integer.parseInt(blocked.getResponse().getHeaders().getFirst("Retry-After")) >= 1);
        assertTrue(blocked.getResponse().getBodyAsString().block().contains("RATE_LIMITED"));

        assertNull(send(filter, "/api/support/ask", "bob", "10.0.0.1", null).getResponse().getStatusCode());
        assertNull(send(filter, "/api/orders", "alice", "10.0.0.1", null).getResponse().getStatusCode());
    }

    @Test
    void forgedForwardedHeaderDoesNotEscapeTheLoginLimit() {
        RateLimitFilter untrusted = filter(redis.getHost(), redis.getMappedPort(6379), false);
        assertEquals(1, blockedLogins(untrusted, "10.0.0.2", "1.1.1.%d"));
        // Behind our proxy the last address is the real client, whatever the client put before it
        RateLimitFilter trusted = filter(redis.getHost(), redis.getMappedPort(6379), true);
        assertEquals(1, blockedLogins(trusted, "10.0.0.3", "1.1.1.%d, 7.7.7.7"));
    }

    @Test
    void webhooksAreNeverLimitedAndRedisOutageLetsRequestsThrough() {
        RateLimitFilter noRedis = filter("localhost", 1, false);
        assertNull(send(noRedis, "/api/orders", "alice", "10.0.0.4", null).getResponse().getStatusCode());
        RateLimitFilter filter = filter(redis.getHost(), redis.getMappedPort(6379), false);
        for (int i = 0; i < 1100; i++) {
            assertNull(send(filter, "/api/payments/webhook", null, "10.0.0.5", null).getResponse().getStatusCode());
        }
    }

    private int blockedLogins(RateLimitFilter filter, String ip, String forwardedPattern) {
        int blocked = 0;
        for (int i = 0; i <= RateLimitFilter.LOGIN.burst(); i++) {
            var status = send(filter, "/api/auth/login", null, ip, forwardedPattern.formatted(i)).getResponse().getStatusCode();
            if (HttpStatus.TOO_MANY_REQUESTS.equals(status)) blocked++;
        }
        return blocked;
    }

    private MockServerWebExchange send(RateLimitFilter filter, String path, String user, String ip, String forwarded) {
        var request = MockServerHttpRequest.post(path).remoteAddress(new InetSocketAddress(ip, 1234));
        if (forwarded != null) request.header("X-Forwarded-For", forwarded);
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        if (user != null) exchange.getAttributes().put(JwtAuthFilter.USER_ID_ATTRIBUTE, user);
        filter.filter(exchange, e -> Mono.empty()).block();
        return exchange;
    }

    private RateLimitFilter filter(String host, int port, boolean trustForwardedFor) {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        factory.start();
        factories.add(factory);
        return new RateLimitFilter(new ReactiveStringRedisTemplate(factory), new ApiErrorWriter(new ObjectMapper()), trustForwardedFor);
    }
}
