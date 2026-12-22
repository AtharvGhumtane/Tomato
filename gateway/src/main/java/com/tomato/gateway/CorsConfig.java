package com.tomato.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

@Configuration
public class CorsConfig {

    /** Runs before authentication, because browsers send preflight requests without a token. */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public CorsWebFilter corsWebFilter(
            @Value("${CORS_ALLOWED_ORIGINS:http://localhost:3000,http://localhost:8080}") String allowedOrigins,
            @Value("${PUBLIC_BASE_URL:}") String publicBaseUrl) {
        CorsConfiguration config = new CorsConfiguration();
        // Behind the HTTPS proxy the gateway cannot tell that /docs is same-origin, so the public URL is listed too
        config.setAllowedOrigins(Stream.concat(Stream.of(allowedOrigins.split(",")), Stream.of(publicBaseUrl))
                .map(origin -> origin.strip().replaceAll("/+$", ""))
                .filter(origin -> !origin.isEmpty())
                .distinct().toList());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));
        config.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, "Idempotency-Key",
                "X-Request-Id", "X-Signature", "Last-Event-ID", HttpHeaders.CACHE_CONTROL));
        config.setExposedHeaders(List.of(HttpHeaders.RETRY_AFTER, "X-Request-Id"));
        config.setMaxAge(Duration.ofHours(1));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return new CorsWebFilter(source);
    }
}
