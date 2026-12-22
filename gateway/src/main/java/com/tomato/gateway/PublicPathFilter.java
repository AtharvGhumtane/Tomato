package com.tomato.gateway;

import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Component
public class PublicPathFilter implements WebFilter, Ordered {

    private final ApiErrorWriter apiErrorWriter;

    public PublicPathFilter(ApiErrorWriter apiErrorWriter) {
        this.apiErrorWriter = apiErrorWriter;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String rawPath = exchange.getRequest().getURI().getRawPath();
        String normalizedPath = exchange.getRequest().getPath().pathWithinApplication().value();

        // Allow internal health checks on the dedicated management port (8081) only
        var localAddr = exchange.getRequest().getLocalAddress();
        if (localAddr != null && localAddr.getPort() == 8081 && "/actuator/health".equals(normalizedPath)) {
            return chain.filter(exchange);
        }

        if (isBlockedPath(rawPath) || isBlockedPath(normalizedPath)) {
            return apiErrorWriter.write(exchange, HttpStatus.NOT_FOUND, "NOT_FOUND", "Path not found");
        }

        ServerHttpRequest.Builder requestBuilder = exchange.getRequest().mutate();
        requestBuilder.headers(headers -> {
            headers.headerNames().stream()
                    .filter(name -> name.toLowerCase().startsWith("x-internal-"))
                    .toList()
                    .forEach(headers::remove);
            if (!headers.containsHeader("X-Request-Id")) {
                headers.add("X-Request-Id", "req_" + UUID.randomUUID());
            }
        });

        return chain.filter(exchange.mutate().request(requestBuilder.build()).build());
    }

    private boolean isBlockedPath(String path) {
        if (path == null) {
            return true;
        }
        String lower = path.toLowerCase();
        return lower.contains("/internal")
                || lower.startsWith("/actuator")
                || lower.contains("%2f")
                || lower.contains("..");
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
