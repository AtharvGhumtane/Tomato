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
        MockServerWebExchange blocked = sendUntilBlocked(filter, "/api/support/ask", "alice", "10.0.0.1", "", RateLimitFilter.SUPPORT);
        assertTrue(Integer.parseInt(blocked.getResponse().getHeaders().getFirst("Retry-After")) >= 1);
        assertTrue(blocked.getResponse().getBodyAsString().block().contains("RATE_LIMITED"));

        assertNull(send(filter, "/api/support/ask", "bob", "10.0.0.1", null).getResponse().getStatusCode());
        assertNull(send(filter, "/api/orders", "alice", "10.0.0.1", null).getResponse().getStatusCode());
    }

    @Test
    void forgedForwardedHeaderDoesNotEscapeTheLoginLimit() {
        RateLimitFilter untrusted = filter(redis.getHost(), redis.getMappedPort(6379), false);
        sendUntilBlocked(untrusted, "/api/auth/login", null, "10.0.0.2", "1.1.1.%d", RateLimitFilter.LOGIN);
        // Behind our proxy the last address is the real client, whatever the client put before it
        RateLimitFilter trusted = filter(redis.getHost(), redis.getMappedPort(6379), true);
        sendUntilBlocked(trusted, "/api/auth/login", null, "10.0.0.3", "1.1.1.%d, 7.7.7.7", RateLimitFilter.LOGIN);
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

    /**
     * On a slow computer the bucket refills a little while it is emptied, and a Redis answer after 250 ms is not
     * counted. So this does not expect the limit at an exact request, only soon after the bucket is empty.
     */
    private MockServerWebExchange sendUntilBlocked(RateLimitFilter filter, String path, String user, String ip,
                                                   String forwardedPattern, RateLimitFilter.Policy policy) {
        for (int i = 0; i < 3 * policy.burst(); i++) {
            MockServerWebExchange exchange = send(filter, path, user, ip, forwardedPattern.formatted(i));
            if (HttpStatus.TOO_MANY_REQUESTS.equals(exchange.getResponse().getStatusCode())) return exchange;
        }
        return fail("Never limited: " + path);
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
