package com.tomato.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;

/**
 * Token buckets in Redis, so the limit holds across gateway instances: per user once authenticated, per IP on
 * public endpoints. Runs after authentication. If Redis is unavailable requests are let through, because losing
 * the limit is better than losing the API.
 */
@Component
public class RateLimitFilter implements WebFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final Duration REDIS_TIMEOUT = Duration.ofMillis(250);

    /** Allows {@code burst} requests at once, refilled at {@code perMinute}. */
    record Policy(String name, int burst, int perMinute) {}

    static final Policy LOGIN = new Policy("login", 60, 60);
    static final Policy EVAL = new Policy("eval", 30, 30);
    static final Policy SUPPORT = new Policy("support", 20, 30); // Each question can cost a paid model call
    static final Policy DEFAULT = new Policy("api", 1000, 6000);

    // Returns 0 when allowed, otherwise the milliseconds until the next token. Uses the Redis clock.
    private static final RedisScript<Long> TAKE_TOKEN = new DefaultRedisScript<>("""
            local burst = tonumber(ARGV[1])
            local perMs = tonumber(ARGV[2]) / 60000
            local time = redis.call('TIME')
            local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
            local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'at')
            local tokens = tonumber(bucket[1]) or burst
            local at = tonumber(bucket[2]) or now
            tokens = math.min(burst, tokens + math.max(0, now - at) * perMs)
            local wait = 0
            if tokens >= 1 then
                tokens = tokens - 1
            else
                wait = math.ceil((1 - tokens) / perMs)
            end
            redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'at', string.format('%.0f', now))
            redis.call('PEXPIRE', KEYS[1], math.ceil(burst / perMs))
            return wait
            """, Long.class);

    private final ReactiveStringRedisTemplate redis;
    private final ApiErrorWriter apiErrorWriter;
    private final boolean trustForwardedFor;

    public RateLimitFilter(
            ReactiveStringRedisTemplate redis,
            ApiErrorWriter apiErrorWriter,
            @Value("${TRUST_X_FORWARDED_FOR:false}") boolean trustForwardedFor) {
        this.redis = redis;
        this.apiErrorWriter = apiErrorWriter;
        this.trustForwardedFor = trustForwardedFor;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        // Payment webhooks are signed and arrive in provider-controlled bursts, so they are never throttled.
        if (!path.startsWith("/api/") || path.startsWith("/api/payments/webhook")) {
            return chain.filter(exchange);
        }
        Policy policy = policyFor(path);
        String userId = exchange.getAttribute(JwtAuthFilter.USER_ID_ATTRIBUTE);
        String caller = userId != null ? "user:" + userId : "ip:" + clientIp(exchange);

        return redis.execute(TAKE_TOKEN, List.of("ratelimit:" + policy.name() + ":" + caller),
                        List.of(String.valueOf(policy.burst()), String.valueOf(policy.perMinute())))
                .next()
                .timeout(REDIS_TIMEOUT)
                .onErrorResume(e -> {
                    log.warn("Rate limit check skipped: {}", e.toString());
                    return Mono.just(0L);
                })
                .defaultIfEmpty(0L)
                .flatMap(waitMs -> {
                    if (waitMs <= 0) {
                        return chain.filter(exchange);
                    }
                    exchange.getResponse().getHeaders()
                            .set(HttpHeaders.RETRY_AFTER, String.valueOf((waitMs + 999) / 1000));
                    return apiErrorWriter.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                            "Too many requests; retry after the time in the Retry-After header");
                });
    }

    private static Policy policyFor(String path) {
        if (path.startsWith("/api/auth/")) { // Everything that checks or sets a password, or creates accounts
            return LOGIN;
        }
        if (path.startsWith("/api/eval/")) {
            return EVAL;
        }
        return path.startsWith("/api/support/") ? SUPPORT : DEFAULT;
    }

    private String clientIp(ServerWebExchange exchange) {
        if (trustForwardedFor) {
            // Only the last entry was added by our own proxy; earlier ones can be forged by the client.
            List<String> forwarded = exchange.getRequest().getHeaders().getValuesAsList("X-Forwarded-For");
            if (!forwarded.isEmpty()) {
                return forwarded.get(forwarded.size() - 1).trim();
            }
        }
        var remote = exchange.getRequest().getRemoteAddress();
        return remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2;
    }
}
